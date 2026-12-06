package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.review.UsageLedger;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
public class EmployeeUsageController {
    private final UsageLedger ledger;

    public EmployeeUsageController(UsageLedger ledger) {
        this.ledger = ledger;
    }

    @GetMapping("/ai-platform/usage/mine")
    @PreAuthorize("@ss.hasPermission('ai-platform:usage:query')")
    public CommonResult<List<UsageLedger.PersonalEntry>> mine(@RequestParam(defaultValue = "0") int offset) {
        var principal = EmployeePrincipal.current();
        return CommonResult.success(ledger.personal(principal, Math.max(0, offset)));
    }
}
