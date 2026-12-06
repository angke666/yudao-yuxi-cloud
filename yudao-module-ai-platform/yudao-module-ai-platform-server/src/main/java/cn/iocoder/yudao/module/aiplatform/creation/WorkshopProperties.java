package cn.iocoder.yudao.module.aiplatform.creation;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.api.creation.Creation.Kind;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import cn.iocoder.yudao.module.aiplatform.security.EmployeeAccess;
import cn.iocoder.yudao.module.aiplatform.studio.StudioSettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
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
    @Autowired
    private StudioSettings studio;
    @Autowired
    private EmployeeAccess employees;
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
        private String appKey;
        private boolean managedIdentity;

        @AssertTrue(message = "托管身份与 APP Key 只能选择一种")
        public boolean isCredentialConfigured() {
            return managedIdentity != StringUtils.hasText(appKey);
        }

        private String appId;
        @AssertTrue(message = "APP 模式需要指定 APP 标识")
        public boolean isAppIdConfigured() {
            return managedIdentity || StringUtils.hasText(appId);
        }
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

    public record Actor(long tenantId, long userId, Tenant binding, URI endpoint,
                        StudioSettings.Binding delegation, String space) {
        public Actor(long tenantId, long userId, Tenant binding, URI endpoint) {
            this(tenantId, userId, binding, endpoint, null, null);
        }
        public String expectedApp() { return delegation == null ? binding.getAppId() : space; }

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

    public Actor currentActor(String space) {
        var principal = EmployeePrincipal.current();
        Tenant tenant = tenants.get(principal.tenant());
        if (tenant == null) throw new ServiceException(403, "当前租户未配置 AI 应用绑定，请联系租户管理员");
        if (tenant.isManagedIdentity()) {
            String action = switch (space) {
                case "creation" -> "ai-platform:creation:use";
                case "assistant" -> "ai-platform:assistant:use";
                default -> throw new ServiceException(403, "未知的业务应用");
            };
            long department = employees.departmentOfActive(principal.employee());
            if (!employees.has(principal.employee(), action)) throw new ServiceException(403, "当前员工无此应用权限");
            var binding = studio.current(space);
            if (!binding.plane().managedIdentity()) throw new ServiceException(403, "当前租户未启用统一身份");
            var delegated = new StudioSettings.Binding(
                    binding.tenantId(), binding.employeeId(), binding.plane(), binding.employee(), department);
            return new Actor(principal.tenant(), principal.employee(), tenant, binding.plane().origin(), delegated, space);
        }
        return new Actor(principal.tenant(), principal.employee(), tenant);
    }
}
