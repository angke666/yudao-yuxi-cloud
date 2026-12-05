package cn.iocoder.yudao.module.aiplatform.controller.admin;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

import cn.iocoder.yudao.framework.common.biz.system.permission.PermissionCommonApi;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties.Actor;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.aiplatform.review.ReviewEngine;
import cn.iocoder.yudao.module.aiplatform.review.UsageLedger;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import cn.iocoder.yudao.module.aiplatform.workflow.ReviewSettings;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.*;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/ai-platform/reviews")
@PreAuthorize("@ss.hasPermission('ai-platform:review:use')")
public class ReviewController {
    private static final String APP = "contract-review";
    private final WorkflowStore store;
    private final ReviewSettings settings;
    private final ReviewEngine engine;
    private final JdbcTemplate db;
    private final UsageLedger usage;
    private final PermissionCommonApi permissions;
    private final AdminUserApi users;

    public ReviewController(
            WorkflowStore store, ReviewSettings settings, ReviewEngine engine, JdbcTemplate db,
            UsageLedger usage, PermissionCommonApi permissions, AdminUserApi users) {
        this.store = store;
        this.settings = settings;
        this.engine = engine;
        this.db = db;
        this.usage = usage;
        this.permissions = permissions;
        this.users = users;
    }

    record Access(
            EmployeePrincipal principal,
            ReviewSettings.Binding binding) {
        public Actor actor(Release release) {
            return binding.actor(principal, release);
        }
    }

    private Access actor() {
        var p = EmployeePrincipal.current();
        var b = settings.getTenants().get(p.tenant());
        if (b == null || !b.configured()) throw new ServiceException(403, "当前租户未完整配置合同审核的发布版本、Agent 或知识来源");
        requireCurrentPermission(p, "ai-platform:review:use");
        return new Access(p, b);
    }

    private void requireCurrentPermission(EmployeePrincipal principal, String action) {
        if (!Boolean.TRUE.equals(permissions.hasAnyPermissions(principal.employee(), action).getCheckedData()))
            throw new ServiceException(403, "当前员工无该合同审核权限");
    }

    public record Input(String subject) {}

    @PostMapping
    public CommonResult<Run> start(
            @RequestBody Input body, @RequestHeader("Idempotency-Key") UUID intent) {
        if (body.subject() == null || !body.subject().matches("[A-Z0-9][A-Z0-9-]{0,63}"))
            throw new ServiceException(400, "请输入有效合同编号");
        var a = actor();
        var b = a.binding();
        var release = new Release(b.version(), b.agent(), b.knowledge(), b.source(), b.appId(), b.origin().toString(), b.testPricing());
        release = store.target(a.principal(), APP, intent, release);
        engine.authorize(a.actor(release), release);
        var run = store.begin(a.principal(), APP, release, intent, body.subject());
        if (!release.equals(run.release())) engine.authorize(a.actor(run.release()), run.release());
        return success(advance(a, run));
    }

    @GetMapping
    public CommonResult<List<String>> list() {
        var a = actor();
        return success(store.recent(a.principal(), APP));
    }

    @GetMapping("/{id}")
    public CommonResult<Run> read(@PathVariable UUID id) {
        var a = actor();
        var run = store.get(a.principal(), APP, id.toString());
        engine.authorize(a.actor(run.release()), run.release());
        return success(run);
    }

    @PostMapping("/{id}/refresh")
    public CommonResult<Run> refresh(@PathVariable UUID id) {
        var a = actor();
        var run = store.get(a.principal(), APP, id.toString());
        engine.authorize(a.actor(run.release()), run.release());
        return success(advance(a, run));
    }

    private Run advance(Access a, Run run) {
        if (!"running".equals(run.state())) return run;
        var principal = a.principal();
        var engineActor = a.actor(run.release());
        if (run.session() == null) {
            store.attach(principal, run, engine.openSession(engineActor, run));
            run = store.get(principal, APP, run.id());
        }
        var attached = run;
        var result = engine.poll(engineActor, attached);
        if (result != null) {
            store.finish(principal, attached, result.evidence(), result.valid(),
                    () -> usage.record(principal, APP, attached, result.usage()));
        }
        return store.get(a.principal(), APP, run.id());
    }

    @GetMapping("/{id}/usage")
    public CommonResult<List<UsageLedger.Entry>> usage(@PathVariable UUID id) {
        var a = actor();
        store.get(a.principal(), APP, id.toString());
        return success(usage.list(a.principal(), APP, id.toString()));
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize(
            "@ss.hasPermission('ai-platform:review:use') and"
                    + " @ss.hasPermission('ai-platform:review:confirm')")
    public CommonResult<String> confirm(@PathVariable UUID id) {
        var a = actor();
        var p = a.principal();
        var run = store.get(p, APP, id.toString());
        engine.authorize(a.actor(run.release()), run.release());
        String receipt =
                store.approve(
                        p,
                        APP,
                        run.id(),
                        approved -> {
                            users.validateUserList(List.of(p.employee())).checkError();
                            engine.authorize(a.actor(approved.release()), approved.release());
                            requireCurrentPermission(p, "ai-platform:review:use");
                            requireCurrentPermission(p, "ai-platform:review:confirm");
                            String ticket = UUID.randomUUID().toString();
                            db.update(
                                    "INSERT INTO"
                                        + " ai_review_ticket(id,tenant_id,run_id,subject,created_by)"
                                        + " VALUES (?,?,?,?,?)",
                                    ticket,
                                    p.tenant(),
                                    approved.id(),
                                    approved.subject(),
                                    p.employee());
                            return ticket;
                        });
        return success(receipt);
    }
}
