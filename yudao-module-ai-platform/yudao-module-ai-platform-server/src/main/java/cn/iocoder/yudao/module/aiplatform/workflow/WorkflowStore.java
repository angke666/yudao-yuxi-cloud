package cn.iocoder.yudao.module.aiplatform.workflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

@Service
public class WorkflowStore {
    public record Release(String version, String agent, String knowledge, String source,
                          String engineApp, String engineOrigin, boolean testPricing) {}

    public record Run(
            String id,
            String subject,
            String state,
            String session,
            String evidence,
            String receipt,
            Release release) {}

    private final JdbcTemplate db;

    public WorkflowStore(JdbcTemplate db) {
        this.db = db;
    }

    public Release target(EmployeePrincipal p, String app, UUID intent, Release current) {
        List<String> ids =
                db.queryForList(
                        "SELECT id FROM ai_platform_run WHERE tenant_id=? AND owner_id=? AND app=?"
                                + " AND intent=?",
                        String.class,
                        p.tenant(),
                        p.employee(),
                        app,
                        intent.toString());
        return ids.isEmpty() ? current : get(p, app, ids.get(0)).release();
    }

    @Transactional
    public Run begin(
            EmployeePrincipal p, String app, Release release, UUID intent, String subject) {
        db.update("""
                INSERT INTO ai_platform_release(tenant_id,app,version,agent,knowledge_id,source_id)
                VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE version=version
                """, p.tenant(), app, release.version, release.agent, release.knowledge, release.source);
        db.update("""
                INSERT INTO ai_platform_release_engine(tenant_id,app,version,engine_app,engine_origin,test_pricing)
                VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE version=version
                """, p.tenant(), app, release.version, release.engineApp, release.engineOrigin, release.testPricing);
        var bound =
                db.queryForObject(
                        """
                        SELECT r.agent,r.knowledge_id,r.source_id,b.engine_app,b.engine_origin,b.test_pricing
                        FROM ai_platform_release r JOIN ai_platform_release_engine b USING(tenant_id,app,version)
                        WHERE r.tenant_id=? AND r.app=? AND r.version=?
                        """,
                        (r, n) ->
                                new Release(
                                        release.version,
                                        r.getString(1),
                                        r.getString(2),
                                        r.getString(3),
                                        r.getString(4),
                                        r.getString(5),
                                        r.getBoolean(6)),
                        p.tenant(),
                        app,
                        release.version);
        if (!release.equals(bound)) throw new ServiceException(409, "已发布的绑定不可覆盖");
        db.update(
                "INSERT INTO"
                        + " ai_platform_run(id,tenant_id,owner_id,app,version,intent,subject,state)"
                        + " VALUES (?,?,?,?,?,?,?,'running') ON DUPLICATE KEY UPDATE id=id",
                UUID.randomUUID().toString(),
                p.tenant(),
                p.employee(),
                app,
                release.version,
                intent.toString(),
                subject);
        String id =
                db.queryForObject(
                        "SELECT id FROM ai_platform_run WHERE tenant_id=? AND owner_id=? AND app=?"
                                + " AND intent=?",
                        String.class,
                        p.tenant(),
                        p.employee(),
                        app,
                        intent.toString());
        Run run = get(p, app, id);
        if (!run.subject.equals(subject)) throw new ServiceException(409, "同一请求号已用于其他内容");
        return run;
    }

    public Run get(EmployeePrincipal p, String app, String id) {
        var rows =
                db.query(
                        "SELECT"
                            + " w.id,w.subject,w.state,w.session_id,w.evidence,w.receipt,r.version,r.agent,r.knowledge_id,r.source_id,b.engine_app,b.engine_origin,b.test_pricing"
                            + " FROM ai_platform_run w JOIN ai_platform_release r ON"
                            + " r.tenant_id=w.tenant_id AND r.app=w.app AND r.version=w.version"
                            + " LEFT JOIN ai_platform_release_engine b ON"
                            + " b.tenant_id=r.tenant_id AND b.app=r.app AND b.version=r.version"
                            + " WHERE w.id=? AND w.tenant_id=? AND w.owner_id=? AND w.app=?",
                        (r, n) ->
                                new Run(
                                        r.getString(1),
                                        r.getString(2),
                                        r.getString(3),
                                        r.getString(4),
                                        r.getString(5),
                                        r.getString(6),
                                        new Release(
                                                r.getString(7),
                                                r.getString(8),
                                                r.getString(9),
                                                r.getString(10),
                                                r.getString(11),
                                                r.getString(12),
                                                r.getBoolean(13))),
                        id,
                        p.tenant(),
                        p.employee(),
                        app);
        if (rows.isEmpty()) throw new ServiceException(404, "运行不存在");
        return rows.get(0);
    }

    public List<String> recent(EmployeePrincipal p, String app) {
        return db.queryForList(
                """
                SELECT w.id FROM ai_platform_run w JOIN ai_platform_release_engine b
                 ON b.tenant_id=w.tenant_id AND b.app=w.app AND b.version=w.version
                WHERE w.tenant_id=? AND w.owner_id=? AND w.app=?
                ORDER BY w.created_at DESC LIMIT 30
                """,
                String.class,
                p.tenant(),
                p.employee(),
                app);
    }

    @Transactional
    public void attach(EmployeePrincipal p, Run run, String session) {
        int updated = db.update(
                "UPDATE ai_platform_run SET session_id=? WHERE id=? AND tenant_id=? AND owner_id=?"
                        + " AND session_id IS NULL",
                session,
                run.id,
                p.tenant(),
                p.employee());
        if (updated == 1) db.update("INSERT INTO ai_platform_usage_sync(run_id) VALUES (?)", run.id);
    }

    @Transactional
    public void finish(EmployeePrincipal p, Run run, String evidence, boolean valid, Runnable recordUsage) {
        int updated = db.update(
                "UPDATE ai_platform_run SET state=?,evidence=? WHERE id=? AND tenant_id=? AND"
                        + " owner_id=? AND state='running'",
                valid ? "waiting" : "failed",
                evidence,
                run.id,
                p.tenant(),
                p.employee());
        if (updated == 1) recordUsage.run();
    }

    /** The domain command and approval receipt commit together on the same data source. */
    @Transactional
    public String approve(
            EmployeePrincipal p, String app, String id, Function<Run, String> localCommand) {
        var states =
                db.queryForList(
                        "SELECT state FROM ai_platform_run WHERE id=? AND tenant_id=? AND"
                                + " owner_id=? AND app=? FOR UPDATE",
                        String.class,
                        id,
                        p.tenant(),
                        p.employee(),
                        app);
        if (states.isEmpty()) throw new ServiceException(404, "运行不存在");
        if ("done".equals(states.get(0))) return get(p, app, id).receipt();
        if (!"waiting".equals(states.get(0))) throw new ServiceException(409, "证据未就绪");
        String receipt = localCommand.apply(get(p, app, id));
        db.update(
                "UPDATE ai_platform_run SET"
                    + " state='done',receipt=?,approved_by=?,approved_at=CURRENT_TIMESTAMP(6) WHERE"
                    + " id=?",
                receipt,
                p.employee(),
                id);
        return receipt;
    }
}
