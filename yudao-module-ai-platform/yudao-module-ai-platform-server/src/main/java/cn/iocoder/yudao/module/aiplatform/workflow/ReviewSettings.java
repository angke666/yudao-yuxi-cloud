package cn.iocoder.yudao.module.aiplatform.workflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.Release;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import jakarta.validation.constraints.AssertTrue;
import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.Map;
import static org.springframework.util.StringUtils.hasText;

@Component
@Getter
@Setter
@Validated
@ConfigurationProperties("yudao.ai-review")
public class ReviewSettings {
    private Map<Long, Binding> tenants = Map.of();

    public boolean enabled(long tenant) {
        var binding = tenants.get(tenant);
        return binding != null && binding.configured();
    }

    @AssertTrue(message = "每个合同审核租户必须绑定不同的 Yuxi APP")
    public boolean isAppAssignmentUnique() {
        var appIds = tenants.values().stream().filter(Binding::configured).map(Binding::appId).toList();
        return appIds.stream().distinct().count() == appIds.size();
    }

    public record Binding(String version, String agent, String knowledge, String source,
                          URI origin, String appId, String appKey, boolean testPricing) {
        public boolean configured() {
            return hasText(version) && hasText(agent) && hasText(knowledge) && hasText(source)
                    && WorkshopProperties.isHttpEndpoint(origin)
                    && hasText(appId) && appId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}")
                    && hasText(appKey)
                    && agent.matches("[a-zA-Z0-9_-]{1,96}")
                    && knowledge.matches("[a-zA-Z0-9_-]{1,96}");
        }

        public WorkshopProperties.Actor actor(EmployeePrincipal principal, Release release) {
            if (!appId.equals(release.engineApp()) || !origin.toString().equals(release.engineOrigin()))
                throw new ServiceException(409, "本次审核需要原发布使用的引擎与 APP");

            var app = new WorkshopProperties.Tenant();
            app.setAppId(appId);
            app.setAppKey(appKey);
            return new WorkshopProperties.Actor(principal.tenant(), principal.employee(), app, origin);
        }

        @Override
        public String toString() {
            return "ReviewBinding[version=" + version + ", appId=" + appId + "]";
        }
    }
}
