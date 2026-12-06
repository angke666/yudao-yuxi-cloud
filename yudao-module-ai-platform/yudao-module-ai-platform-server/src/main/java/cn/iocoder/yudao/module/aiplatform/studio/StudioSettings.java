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
            @Valid Map<Long, Member> employees,
            boolean managedIdentity, boolean testPricing, String runAuthorizationKey) {
        @org.springframework.boot.context.properties.bind.ConstructorBinding
        public Plane {}

        public Plane(URI origin, String instanceId, String signingKey, Map<Long, Member> employees) {
            this(origin, instanceId, signingKey, employees, false, false, null);
        }

        @Override
        public String toString() {
            return "StudioPlane[instanceId=" + instanceId + ", managedIdentity=" + managedIdentity + "]";
        }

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
            if (managedIdentity) return (employees == null || employees.isEmpty()) && runAuthorizationKey != null
                    && runAuthorizationKey.length() >= 32 && !runAuthorizationKey.equals(signingKey);
            if (employees == null) return false;
            return employees.values().stream().map(Member::uid).distinct().count()
                    == employees.size();
        }
    }

    @AssertTrue
    public boolean isDedicated() {
        if (tenants == null) return false;
        var keys = new HashSet<String>();
        for (Plane plane : tenants.values()) {
            if (plane == null || !keys.add(plane.signingKey())) return false;
            if (plane.managedIdentity() && !keys.add(plane.runAuthorizationKey())) return false;
        }
        return tenants.values().stream()
                                .map(p -> p.origin().resolve("/").normalize())
                                .distinct()
                                .count()
                        == tenants.size()
                && tenants.values().stream().map(Plane::instanceId).distinct().count()
                        == tenants.size();
    }

    public record Binding(long tenantId, long employeeId, Plane plane, Member employee, long department) {
        public Binding(long tenantId, long employeeId, Plane plane, Member employee) {
            this(tenantId, employeeId, plane, employee, 0);
        }
        public String assertion(String method, String target, String space, boolean promptWrite) {
            long now = java.time.Instant.now().getEpochSecond();
            return cn.hutool.jwt.JWT.create()
                    .setSigner("HS256", plane.signingKey().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .setPayload("iss", "yudao-studio").setPayload("aud", "yuxi-studio:" + plane.instanceId())
                    .setPayload("sub", employee.uid()).setPayload("role", employee.role())
                    .setPayload("managed", plane.managedIdentity()).setPayload("space", space)
                    .setPayload("prompt_write", promptWrite).setPayload("tenant", tenantId)
                    .setPayload("department", department).setPayload("employee", employeeId).setPayload("method", method).setPayload("target", target)
                    .setPayload("jti", UUID.randomUUID().toString()).setPayload("iat", now).setPayload("exp", now + 30).sign();
        }
    }

    public static Binding managed(Plane plane, EmployeePrincipal p, String space, String role) {
        String issuer = "urn:yudao:tenant:" + p.tenant();
        String uid = "oidc:" + cn.hutool.crypto.digest.DigestUtil.sha256Hex(issuer + "\0" + p.employee() + ":" + space);
        return new Binding(p.tenant(), p.employee(), plane, new Member(uid, role));
    }


    public enum Provision {
        READY, TENANT_MISSING, EMPLOYEE_MISSING
    }

    public Provision provision(EmployeePrincipal principal) {
        var plane = tenants.get(principal.tenant());
        if (plane == null) return Provision.TENANT_MISSING;
        return plane.managedIdentity() || plane.employees().containsKey(principal.employee()) ? Provision.READY : Provision.EMPLOYEE_MISSING;
    }

    public Binding current() {
        return current("studio");
    }

    public Binding current(String space) {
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
        switch (provision(principal)) {
            case TENANT_MISSING -> throw new ServiceException(403, "当前租户未配置 AI 工作台，请联系管理员绑定该租户的 Yuxi 实例");
            case EMPLOYEE_MISSING -> throw new ServiceException(403, "当前员工尚未绑定 Yuxi 工作台账号，请联系租户管理员完成员工映射");
        }
        var plane = tenants.get(principal.tenant());
        if (plane.managedIdentity()) return managed(plane, principal, space, "user");
        return new Binding(principal.tenant(), principal.employee(), plane, plane.employees().get(principal.employee()));
    }
}
