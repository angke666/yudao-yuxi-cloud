package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.hutool.crypto.digest.HMac;
import cn.hutool.crypto.digest.HmacAlgorithm;
import cn.iocoder.yudao.framework.common.biz.system.permission.PermissionCommonApi;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.aiplatform.studio.StudioSettings;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import jakarta.annotation.security.PermitAll;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import java.util.UUID;

@RestController
public class ManagedRunAuthorization {
    private final StudioSettings settings;
    private final PermissionCommonApi permissions;
    private final AdminUserApi users;
    private final StringRedisTemplate redis;

    public ManagedRunAuthorization(StudioSettings settings, PermissionCommonApi permissions,
                                   AdminUserApi users, StringRedisTemplate redis) {
        this.settings = settings;
        this.permissions = permissions;
        this.users = users;
        this.redis = redis;
    }

    public record Check(long tenant, long employee, String space, UUID nonce, long expires) {}

    public record Decision(boolean allowed, Long department) {}

    @PermitAll
    @PostMapping("/ai-platform/internal/authorize-run")
    public CommonResult<Decision> check(@RequestBody Check body, @RequestHeader("X-Yudao-Run-Signature") String signature) {
        var plane = settings.getTenants().get(body.tenant());
        long now = Instant.now().getEpochSecond();
        if (plane == null || !plane.managedIdentity() || body.employee() <= 0 || body.nonce() == null
                || !Long.valueOf(body.tenant()).equals(TenantContextHolder.getTenantId())
                || body.expires() < now || body.expires() > now + 30 || !signature.matches("[a-f0-9]{64}"))
            throw new ServiceException(403, "无效的执行授权委托");
        String action = switch (body.space()) {
            case "creation" -> "ai-platform:creation:use";
            case "assistant" -> "ai-platform:assistant:use";
            case "studio" -> "ai-platform:studio:chat:view";
            case "schedules" -> "ai-platform:studio:schedules:view";
            default -> throw new ServiceException(403, "未知的执行权限");
        };
        String input = String.join("\n", "yudao-run-authorization-v1", plane.instanceId(),
                Long.toString(body.tenant()), Long.toString(body.employee()), body.space(),
                body.nonce().toString(), Long.toString(body.expires()));
        var mac = new HMac(HmacAlgorithm.HmacSHA256, plane.runAuthorizationKey().getBytes(StandardCharsets.UTF_8));
        if (!MessageDigest.isEqual(HexFormat.of().parseHex(signature), mac.digest(input.getBytes(StandardCharsets.UTF_8)))
                || !Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("ai:run:nonce:" + body.nonce(), "1", Duration.ofSeconds(40))))
            throw new ServiceException(403, "无效的执行授权委托");
        Long department = users.validateUser(body.employee()).getDeptId();
        boolean allowed = Boolean.TRUE.equals(permissions.hasAnyPermissions(body.employee(), action).getCheckedData());
        if (allowed && ("studio".equals(body.space()) || "schedules".equals(body.space()))) {
            String write = "studio".equals(body.space()) ? "ai-platform:studio:chat:write" : "ai-platform:studio:schedules:write";
            allowed = Boolean.TRUE.equals(permissions.hasAnyPermissions(body.employee(), write).getCheckedData());
        }
        return CommonResult.success(new Decision(allowed, department));
    }
}
