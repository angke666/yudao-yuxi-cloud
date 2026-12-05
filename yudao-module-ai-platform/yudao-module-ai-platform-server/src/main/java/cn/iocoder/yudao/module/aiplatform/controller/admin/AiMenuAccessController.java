package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import cn.iocoder.yudao.module.aiplatform.studio.StudioSettings;
import cn.iocoder.yudao.module.aiplatform.workflow.ReviewSettings;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/** Local provisioning for the signed-in employee. System owns the menu tree and all grants. */
@RestController
public class AiMenuAccessController {
    public record Access(boolean studio, boolean creation, boolean assistants, boolean reviews) {}

    private final StudioSettings studio;
    private final WorkshopProperties workshop;
    private final ReviewSettings reviews;

    public AiMenuAccessController(StudioSettings studio, WorkshopProperties workshop, ReviewSettings reviews) {
        this.studio = studio;
        this.workshop = workshop;
        this.reviews = reviews;
    }

    @GetMapping("/ai-platform/menu-access")
    @PreAuthorize("isAuthenticated()")
    public CommonResult<Access> current() {
        return success(forEmployee(EmployeePrincipal.current()));
    }

    Access forEmployee(EmployeePrincipal employee) {
        var tenant = workshop.getTenants().get(employee.tenant());
        return new Access(studio.provision(employee) == StudioSettings.Provision.READY,
                tenant != null && !tenant.getAgents().isEmpty(),
                tenant != null && !tenant.getAssistants().isEmpty(),
                reviews.hasEmployee(employee.tenant(), employee.employee()));
    }
}
