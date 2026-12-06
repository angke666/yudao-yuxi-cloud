package cn.iocoder.yudao.module.aiplatform.studio;

import cn.iocoder.yudao.module.aiplatform.review.UsageLedger;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;

@Component
public class ManagedUsageCollector {
    private static final Logger log = LoggerFactory.getLogger(ManagedUsageCollector.class);
    private final StudioSettings settings;
    private final UsageLedger ledger;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public ManagedUsageCollector(StudioSettings settings, UsageLedger ledger, ObjectMapper json) {
        this.settings = settings;
        this.ledger = ledger;
        this.json = json;
    }

    @Scheduled(initialDelay = 4000, fixedDelay = 5000)
    public void collect() {
        for (var tenant : settings.getTenants().entrySet()) {
            if (!tenant.getValue().managedIdentity()) continue;
            try {
                collect(tenant.getKey(), tenant.getValue());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                log.warn("租户 {} 的引擎用量等待重试，异常 {}", tenant.getKey(), failure.getClass().getSimpleName());
            }
        }
    }

    private void collect(long tenant, StudioSettings.Plane plane) throws Exception {
        String target = "/api/internal/yudao/usage";
        var source = new StudioSettings.Binding(tenant, 0, plane, new StudioSettings.Member("tenant-meter", "service"));
        var request = signed(source, "GET", target).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IllegalStateException("引擎用量读取失败 " + response.statusCode());
        var page = json.readTree(response.body());
        if (!page.path("data").isArray() || page.path("data").size() > 100)
            throw new IllegalStateException("引擎用量回执格式无效");
        var receipts = new ArrayList<String>();
        for (var item : page.path("data")) {
            String app = item.path("space").asText("");
            long employee = item.path("employee").asLong(0);
            String thread = item.path("session").asText("");
            if (employee <= 0 || thread.isBlank() || !Set.of("studio", "creation", "assistant").contains(app))
                throw new IllegalStateException("用量缺少可信归属");
            String correlation = UUID.nameUUIDFromBytes(thread.getBytes(StandardCharsets.UTF_8)).toString();
            ledger.recordManagedOperation(new EmployeePrincipal(tenant, employee), app, plane.instanceId(), correlation,
                    thread, item.path("agent").asText(null),
                    plane.testPricing(), UsageLedger.Operation.from(item));
            long id = item.path("id").asLong(0), revision = item.path("revision").asLong(0);
            if (id <= 0 || revision <= 0) throw new IllegalStateException("用量回执编号无效");
            receipts.add(id + "." + revision);
        }
        if (!receipts.isEmpty()) {
            String ack = target + "/ack?receipts=" + String.join(",", receipts);
            var result = http.send(signed(source, "POST", ack).POST(HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.discarding());
            if (result.statusCode() != 200) throw new IllegalStateException("引擎回执确认失败 " + result.statusCode());
        }
    }

    private static HttpRequest.Builder signed(StudioSettings.Binding source, String method, String target) {
        return HttpRequest.newBuilder(source.plane().origin().resolve(target)).timeout(Duration.ofSeconds(8))
                .header("Authorization", "YudaoMeter " + source.assertion(method, target, "meter", false));
    }
}
