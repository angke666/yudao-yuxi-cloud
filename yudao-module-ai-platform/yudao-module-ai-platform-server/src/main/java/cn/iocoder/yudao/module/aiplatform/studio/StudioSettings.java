package cn.iocoder.yudao.module.aiplatform.studio;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.*;

@Component
@Validated
@Getter
@Setter
@ConfigurationProperties("yudao.ai-studio")
public class StudioSettings {
    private boolean cookieSecure = true;
    @Valid private Map<Long, Plane> tenants = Map.of();

    public record Member(
            @NotBlank String uid,
            @Pattern(regexp = "user|admin|superadmin") @NotBlank String role) {}

    public record Plane(
            @NotNull URI origin,
            @NotBlank String instanceId,
            @NotNull @Size(min = 32) String signingKey,
            @NotNull @Valid Map<Long, Member> employees) {
        @AssertTrue
        public boolean isSafeOrigin() {
            return origin != null
                    && Set.of("https", "http").contains(origin.getScheme())
                    && origin.getHost() != null
                    && origin.getUserInfo() == null
                    && origin.getQuery() == null
                    && origin.getFragment() == null
                    && (origin.getPath().isEmpty() || origin.getPath().equals("/"));
        }

        @AssertTrue
        public boolean isPersonalMapping() {
            if (employees == null) return false;
            return employees.values().stream().map(Member::uid).distinct().count()
                    == employees.size();
        }
    }

    @AssertTrue
    public boolean isDedicated() {
        return tenants != null
                && tenants.values().stream()
                                .map(p -> p.origin().resolve("/").normalize())
                                .distinct()
                                .count()
                        == tenants.size()
                && tenants.values().stream().map(Plane::instanceId).distinct().count()
                        == tenants.size()
                && tenants.values().stream().map(Plane::signingKey).distinct().count()
                        == tenants.size();
    }

    public record Binding(long tenantId, long employeeId, Plane plane, Member employee) {}

    public Binding current() {
        var principal = EmployeePrincipal.current();
        if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof
                org.springframework.web.context.request.ServletRequestAttributes context) {
            String visited = context.getRequest().getHeader("visit-tenant-id");
            if (visited != null
                    && !visited.isBlank()
                    && !visited.equals(Long.toString(principal.tenant())))
                throw new ServiceException(403, "请在本人所属租户使用完整工作台");
        }
        var plane = tenants.get(principal.tenant());
        var member = plane == null ? null : plane.employees().get(principal.employee());
        if (member == null) throw new ServiceException(403, "尚未开通原生 AI 工作台");
        return new Binding(principal.tenant(), principal.employee(), plane, member);
    }
}
