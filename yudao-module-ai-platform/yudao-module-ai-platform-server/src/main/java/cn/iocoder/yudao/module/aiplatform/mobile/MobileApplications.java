package cn.iocoder.yudao.module.aiplatform.mobile;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

@Service
public class MobileApplications {
    public record Channel(@Min(0) int latest, @Min(0) int minimum, @Min(0) @Max(100) int rollout,
                          @NotNull @Size(max=2048) String url, @NotNull @Size(max=1000) String notes) {
        void validate() {
            https(url);
            if (minimum > latest || (latest > 0 && url.isBlank()))
                throw new ServiceException(400, "请填写有效的升级地址，最低版本不能超过最新版本");
        }
    }

    public record Shortcut(@NotBlank @Size(max=24) String label, @NotBlank @Size(max=64) String target) {}
    public record Settings(@NotBlank @Size(max=48) String name, @NotNull @Size(max=2048) String logo,
                           @NotNull @Size(max=200) String welcome, @NotNull @Size(max=48) String homeAssistant,
                           @NotNull @Size(max=8) List<@NotNull @Valid Shortcut> shortcuts,
                           @NotNull @Size(max=16000) String agreement, @NotNull @Size(max=16000) String privacy,
                           @NotNull @Valid Channel android, @NotNull @Valid Channel ios) {}
    public record Publish(@NotNull @Min(0) Long baseRevision, @NotNull @Valid Settings settings) {}
    public record Release(long revision, Settings settings) {}
    public record Entry(long revision, long publisher, String publishedAt) {}
    public record Update(String action, int latest, String url, String notes) {}
    public record Client(long revision, String name, String logo, String welcome, String homeAssistant, List<Shortcut> shortcuts, Update update) {}

    static final Channel DISABLED = new Channel(0, 0, 100, "", "");
    static final Settings DEFAULT = new Settings("企业助手", "", "", "", List.of(), "", "", DISABLED, DISABLED);
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final WorkshopProperties workshop;

    public MobileApplications(JdbcTemplate db, ObjectMapper json, WorkshopProperties workshop) {
        this.db = db;
        this.json = json;
        this.workshop = workshop;
    }

    public List<String> assistants(long tenant) {
        var binding = workshop.getTenants().get(tenant);
        return binding == null ? List.of() : binding.getAssistants().keySet().stream().sorted().toList();
    }

    public Release read(long tenant, Long revision) {
        if (revision != null && revision == 0) return new Release(0, DEFAULT);
        String query = "SELECT revision, settings FROM mobile_app_release WHERE tenant_id=? ";
        Object[] args = revision == null ? new Object[]{tenant} : new Object[]{tenant, revision};
        var rows = db.query(query + (revision == null ? "ORDER BY revision DESC LIMIT 1" : "AND revision=?"),
                (rs, i) -> new Release(rs.getLong(1), decode(rs.getString(2))), args);
        if (!rows.isEmpty()) return rows.get(0);
        if (revision != null) throw new ServiceException(404, "发布记录不存在");
        return new Release(0, DEFAULT);
    }

    public List<Entry> history(long tenant) {
        return db.query("SELECT revision,publisher,created_at FROM mobile_app_release WHERE tenant_id=? ORDER BY revision DESC LIMIT 50",
                (rs, i) -> new Entry(rs.getLong(1), rs.getLong(2), rs.getString(3)), tenant);
    }

    public Release publish(EmployeePrincipal actor, Publish command) {
        Settings value = command.settings();
        https(value.logo());
        value.android().validate();
        value.ios().validate();
        var allowed = assistants(actor.tenant());
        var targets = new HashSet<>(List.of("profile", "agreement", "privacy"));
        allowed.forEach(code -> targets.add("assistant:" + code));
        for (Shortcut link : value.shortcuts())
            if (!targets.remove(link.target())) throw new ServiceException(400, "首页入口无效或重复");
        if (!value.homeAssistant().isEmpty() && !allowed.contains(value.homeAssistant()))
            throw new ServiceException(400, "首页助手须从当前租户已开通的助手中选择");
        Release current = read(actor.tenant(), null);
        long next = command.baseRevision() + 1;
        if (current.revision() == next && current.settings().equals(value)) return current;
        if (current.revision() != command.baseRevision()) throw conflict();
        try {
            db.update("INSERT INTO mobile_app_release(tenant_id,revision,publisher,settings) VALUES (?,?,?,?)",
                    actor.tenant(), next, actor.employee(), json.writeValueAsString(value));
        } catch (DuplicateKeyException e) {
            Release winner = read(actor.tenant(), next);
            if (winner.settings().equals(value)) return winner;
            throw conflict();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("配置序列化失败", e);
        }
        return new Release(next, value);
    }

    public Client client(EmployeePrincipal actor, String channel, int build) {
        Release release = read(actor.tenant(), null);
        Settings s = release.settings();
        Channel policy = switch (channel) {
            case "android" -> s.android();
            case "ios" -> s.ios();
            case "h5", "weixin" -> DISABLED;
            default -> throw new ServiceException(400, "未知客户端渠道");
        };
        int bucket = Math.floorMod(Objects.hash(actor.tenant(), actor.employee(), channel), 100);
        return new Client(release.revision(), s.name(), s.logo(), s.welcome(), s.homeAssistant(), s.shortcuts(),
                update(policy, build, bucket));
    }

    static Update update(Channel policy, int build, int bucket) {
        if (build < 0) throw new ServiceException(400, "客户端版本号无效");
        if (build < policy.minimum()) return new Update("required", policy.latest(), policy.url(), policy.notes());
        if (build < policy.latest() && bucket < policy.rollout())
            return new Update("available", policy.latest(), policy.url(), policy.notes());
        return new Update("none", 0, "", "");
    }

    private static ServiceException conflict() {
        return new ServiceException(409, "配置已由其他管理员更新，请重新加载");
    }

    private static void https(String value) {
        if (value.isEmpty()) return;
        try {
            URI uri = URI.create(value);
            if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null) return;
        } catch (IllegalArgumentException ignored) {
            // Report the same validation error for malformed and unsupported URLs.
        }
        throw new ServiceException(400, "图片和升级地址须为有效 HTTPS 地址");
    }

    private Settings decode(String source) {
        try { return json.readValue(source, Settings.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException("无法读取移动配置", e); }
    }
}
