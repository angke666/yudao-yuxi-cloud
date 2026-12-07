package cn.iocoder.yudao.module.ragflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Getter
@Setter
@Validated
@ConfigurationProperties("yudao.ragflow")
public class RagflowProperties {
    private URI baseUrl;
    @Valid private Map<Long, Binding> tenants = new LinkedHashMap<>();

    @Getter @Setter
    public static class Binding {
        @NotBlank private String apiKey;
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]+") private String datasetId;
        @Valid private Map<String, Assistant> assistants = new LinkedHashMap<>();
        private Set<String> memoryIds = Set.of();
        private Set<String> mcpIds = Set.of();
        private Set<String> compilationGroupIds = Set.of();
        @Valid private Map<String, BusinessTool> tools = new LinkedHashMap<>();
    }

    public record Assistant(@NotBlank String name, @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]+") String agentId) {}
    public record BusinessTool(@NotBlank String name, @NotBlank @Pattern(regexp = "https?://.+") String url,
                               @NotBlank @Pattern(regexp = "(?!business_subject$)[A-Za-z0-9_]+") String queryParameter,
                               String bearerToken) {
        @Override public String toString() { return "BusinessTool[" + name + "]"; }
    }

    public record Scope(long tenantId, long userId, Binding binding, Map<String, Assistant> assistants) {
        public Scope(long tenantId, long userId, Binding binding) {
            this(tenantId, userId, binding, binding.getAssistants());
        }
        public String subject() { return "yudao:" + tenantId + ":admin:" + userId; }
        public Assistant assistant(String code) {
            Assistant value = assistants.get(code);
            if (value == null) throw new ServiceException(404, "当前租户未配置该助手");
            return value;
        }
    }

    public Scope currentScope() {
        LoginUser login = SecurityFrameworkUtils.getLoginUser();
        if (login == null || login.getTenantId() == null) throw new ServiceException(401, "请先登录");
        if (!UserTypeEnum.ADMIN.getValue().equals(login.getUserType())) throw new ServiceException(403, "需要管理端工作台账号");
        Long tenant = TenantContextHolder.getRequiredTenantId();
        if (!tenant.equals(login.getTenantId())) throw new ServiceException(403, "请使用所属租户账号访问 AI 工作台");
        Binding binding = tenants.get(tenant);
        if (binding == null) throw new ServiceException(403, "当前租户尚未开通 AI 工作台");
        return new Scope(tenant, login.getId(), binding);
    }
}
