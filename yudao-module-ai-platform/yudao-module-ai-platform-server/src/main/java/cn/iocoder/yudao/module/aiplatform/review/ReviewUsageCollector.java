package cn.iocoder.yudao.module.aiplatform.review;

import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import cn.iocoder.yudao.module.aiplatform.workflow.ReviewSettings;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Recover already-started contract usage without the employee's web session. */
@Component
public class ReviewUsageCollector {
    private static final Logger log = LoggerFactory.getLogger(ReviewUsageCollector.class);
    private final JdbcTemplate db;
    private final WorkflowStore store;
    private final ReviewSettings settings;
    private final ReviewEngine engine;
    private final UsageLedger ledger;

    public ReviewUsageCollector(JdbcTemplate db, WorkflowStore store, ReviewSettings settings,
                                ReviewEngine engine, UsageLedger ledger) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.engine = engine;
        this.ledger = ledger;
    }

    private record Pending(EmployeePrincipal principal, String runId) {}

    @Scheduled(initialDelay = 5000, fixedDelay = 5000)
    public void collect() {
        if (settings.getTenants().values().stream().noneMatch(ReviewSettings.Binding::configured)) return;
        var due = db.query("""
                SELECT r.tenant_id,r.owner_id,r.id
                FROM ai_platform_usage_sync s JOIN ai_platform_run r ON r.id=s.run_id
                WHERE r.app='contract-review' AND s.next_poll_at<=CURRENT_TIMESTAMP(6)
                ORDER BY s.next_poll_at,s.run_id LIMIT 16
                """, (row, index) -> new Pending(new EmployeePrincipal(row.getLong(1), row.getLong(2)), row.getString(3)));
        for (var pending : due) {
            int claimed = db.update("""
                    UPDATE ai_platform_usage_sync SET next_poll_at=CURRENT_TIMESTAMP(6)+INTERVAL 30 SECOND
                    WHERE run_id=? AND next_poll_at<=CURRENT_TIMESTAMP(6)
                    """, pending.runId());
            if (claimed == 1) collect(pending);
        }
    }

    private void collect(Pending pending) {
        try {
            var principal = pending.principal();
            var binding = settings.getTenants().get(principal.tenant());
            if (binding == null || !binding.configured()) return;
            var run = store.get(principal, "contract-review", pending.runId());
            var operations = engine.collectUsage(binding.actor(principal, run.release()), run);
            if (operations != null) ledger.record(principal, "contract-review", run, operations);
        } catch (RuntimeException error) {
            log.warn("合同审核用量待重试，runId={}，异常类型={}", pending.runId(), error.getClass().getSimpleName());
        }
    }
}
