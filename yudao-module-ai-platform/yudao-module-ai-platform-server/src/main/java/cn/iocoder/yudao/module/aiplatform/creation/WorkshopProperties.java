package cn.iocoder.yudao.module.aiplatform.creation;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.api.creation.Creation.Kind;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

@Getter
@Setter
@Validated
@ConfigurationProperties("yudao.ai-workshop")
public class WorkshopProperties {
    @NotNull private URI baseUrl;
    @Valid private Map<Long, Tenant> tenants = new LinkedHashMap<>();

    @AssertTrue(message = "Yuxi 地址须为 HTTP(S) 服务地址")
    public boolean isValidEndpoint() {
        return isHttpEndpoint(baseUrl);
    }

    public static boolean isHttpEndpoint(URI endpoint) {
        return endpoint != null && ("http".equals(endpoint.getScheme()) || "https".equals(endpoint.getScheme()))
                && endpoint.getHost() != null && endpoint.getUserInfo() == null && endpoint.getQuery() == null
                && endpoint.getFragment() == null;
    }

    @Getter
    @Setter
    public static class Tenant {
        @NotBlank private String appKey;
        @NotBlank private String appId;
        private Map<Kind, @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String> agents = new LinkedHashMap<>();

        private Map<@Pattern(regexp = "[a-z][a-z0-9-]{0,47}") String,
                    @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String> assistants = new LinkedHashMap<>();

        /** Public menu alias to an enabled Yuxi chat model, scoped to this tenant and assistant. */
        private Map<String, Map<@Pattern(regexp = "[a-zA-Z0-9_-]{1,48}") String, @NotBlank String>>
                assistantModels = new LinkedHashMap<>();

        private Map<String, java.util.Set<String>> toolReviewFields = new LinkedHashMap<>();
        private Map<String, java.util.Set<String>> toolResultFields = new LinkedHashMap<>();

        @AssertTrue(message = "对话助手须独立绑定有效的引擎资源")
        public boolean isValidAssistants() {
            return assistants != null && !assistants.containsValue(null)
                    && new HashSet<>(assistants.values()).size() == assistants.size()
                    && agents != null && java.util.Collections.disjoint(agents.values(), assistants.values());
        }

        @AssertTrue(message = "所有已启用创作类型须分别绑定一个助手")
        public boolean isValidAgents() {
            return agents != null && (!agents.isEmpty() || (assistants != null && !assistants.isEmpty())) && !agents.containsValue(null)
                    && new HashSet<>(agents.values()).size() == agents.size();
        }
    }

    public record Actor(long tenantId, long userId, Tenant binding, URI endpoint) {
        public Actor(long tenantId, long userId, Tenant binding) {
            this(tenantId, userId, binding, null);
        }

        public String externalUser() {
            return "tenant-" + tenantId + "-employee-" + userId;
        }
        public String agent(Kind kind) {
            String slug = binding.getAgents().get(kind);
            if (slug == null) throw new ServiceException(403, "该租户未开通此创作类型");
            return slug;
        }
        public Kind kind(String slug) {
            return binding.getAgents().entrySet().stream().filter(e -> e.getValue().equals(slug))
                    .map(Map.Entry::getKey).findFirst().orElseThrow(() -> new ServiceException(404, "作品不存在"));
        }
    }

    public Actor currentActor() {
        var principal = EmployeePrincipal.current();
        Tenant tenant = tenants.get(principal.tenant());
        if (tenant == null) throw new ServiceException(403, "当前租户未配置 AI 应用绑定，请联系租户管理员");
        return new Actor(principal.tenant(), principal.employee(), tenant);
    }
}
