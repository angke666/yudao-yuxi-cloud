package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.aiplatform.mobile.MobileApplications;
import cn.iocoder.yudao.module.aiplatform.mobile.MobileApplications.*;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import jakarta.annotation.security.PermitAll;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/ai-platform/mobile-app")
public class MobileAppController {
    private final MobileApplications apps;
    public MobileAppController(MobileApplications apps) { this.apps = apps; }

    @GetMapping("/settings")
    @PreAuthorize("@ss.hasPermission('mobile-app:settings:query')")
    public CommonResult<Release> settings(@RequestParam(required=false) Long revision) {
        return success(apps.read(EmployeePrincipal.current().tenant(), revision));
    }

    @GetMapping("/assistants")
    @PreAuthorize("@ss.hasPermission('mobile-app:settings:query')")
    public CommonResult<List<String>> assistants() { return success(apps.assistants(EmployeePrincipal.current().tenant())); }

    @GetMapping("/history")
    @PreAuthorize("@ss.hasPermission('mobile-app:settings:query')")
    public CommonResult<List<Entry>> history() { return success(apps.history(EmployeePrincipal.current().tenant())); }

    @PostMapping("/publish")
    @PreAuthorize("@ss.hasPermission('mobile-app:settings:publish')")
    public CommonResult<Release> publish(@RequestBody @Valid Publish body) {
        return success(apps.publish(EmployeePrincipal.current(), body));
    }

    @GetMapping("/client")
    @PreAuthorize("isAuthenticated()")
    public CommonResult<Client> client(@RequestParam String channel, @RequestParam(defaultValue="0") int build) {
        return success(apps.client(EmployeePrincipal.current(), channel, build));
    }

    // Registration can display only the two published legal texts for the selected tenant.
    @PermitAll
    @GetMapping("/legal/{kind:agreement|privacy}")
    public CommonResult<String> legal(@PathVariable String kind) {
        var settings = apps.read(TenantContextHolder.getRequiredTenantId(), null).settings();
        return success("agreement".equals(kind) ? settings.agreement() : settings.privacy());
    }
}
