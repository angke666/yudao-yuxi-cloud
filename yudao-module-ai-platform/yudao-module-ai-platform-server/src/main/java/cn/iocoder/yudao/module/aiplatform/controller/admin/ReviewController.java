package cn.iocoder.yudao.module.aiplatform.controller.admin;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.review.ReviewEngine;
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

    public ReviewController(
            WorkflowStore store, ReviewSettings settings, ReviewEngine engine, JdbcTemplate db) {
        this.store = store;
        this.settings = settings;
        this.engine = engine;
        this.db = db;
    }

    record Access(
            EmployeePrincipal principal,
            ReviewSettings.Binding binding,
            ReviewSettings.Credential credential) {}

    private Access actor() {
        var p = EmployeePrincipal.current();
        var b = settings.getTenants().get(p.tenant());
        if (b == null || !b.configured()) throw new ServiceException(403, "当前租户未完整配置合同审核的发布版本、Agent 或知识来源");
        if (!settings.hasEmployee(p.tenant(), p.employee()))
            throw new ServiceException(403, "当前员工尚未绑定合同审核所需的 Agent 与知识库凭据");
        return new Access(p, b, b.employees().get(p.employee()));
    }

    public record Input(String subject) {}

    @PostMapping
    public CommonResult<Run> start(
            @RequestBody Input body, @RequestHeader("Idempotency-Key") UUID intent) {
        if (body.subject() == null || !body.subject().matches("[A-Z0-9][A-Z0-9-]{0,63}"))
            throw new ServiceException(400, "请输入有效合同编号");
        var a = actor();
        var b = a.binding();
        var release = new Release(b.version(), b.agent(), b.knowledge(), b.source());
        release = store.target(a.principal(), APP, intent, release);
        engine.authorize(a.credential(), release);
        var run = store.begin(a.principal(), APP, release, intent, body.subject());
        if (!release.equals(run.release())) engine.authorize(a.credential(), run.release());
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
        engine.authorize(a.credential(), run.release());
        return success(run);
    }

    @PostMapping("/{id}/refresh")
    public CommonResult<Run> refresh(@PathVariable UUID id) {
        var a = actor();
        var run = store.get(a.principal(), APP, id.toString());
        engine.authorize(a.credential(), run.release());
        return success(advance(a, run));
    }

    private Run advance(Access a, Run run) {
        if (!"running".equals(run.state())) return run;
        if (run.session() == null)
            store.attach(a.principal(), run, engine.start(a.credential(), run));
        else {
            var result = engine.poll(a.credential(), run);
            if (result != null) store.finish(a.principal(), run, result.evidence(), result.valid());
        }
        return store.get(a.principal(), APP, run.id());
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize(
            "@ss.hasPermission('ai-platform:review:use') and"
                    + " @ss.hasPermission('ai-platform:review:confirm')")
    public CommonResult<String> confirm(@PathVariable UUID id) {
        var a = actor();
        var p = a.principal();
        var run = store.get(p, APP, id.toString());
        engine.authorize(a.credential(), run.release());
        String receipt =
                store.approve(
                        p,
                        APP,
                        run.id(),
                        approved -> {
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
