package cn.iocoder.yudao.module.aiplatform.studio;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.function.Predicate;

class StudioPolicyTest {
    static Predicate<String> with(String... rights) {
        Set<String> granted = Set.of(rights);
        return permission -> granted.contains(permission.replace("ai-platform:studio:", ""));
    }

    @Test
    void pagesAndMutationsAreIndependent() throws Exception {
        var policy = new StudioPolicy(new ObjectMapper());
        var reader = with("agents:view");
        assertTrue(policy.matches("/api/agent", "GET", reader));
        assertTrue(
                policy.matches(
                        "/api/system/resources/agent/bot/owner",
                        "PUT",
                        with("agents:view", "agents:transfer")));
        assertFalse(
                policy.matches(
                        "/api/system/resources/knowledge/kb/owner",
                        "PUT",
                        with("agents:view", "agents:transfer")));
        assertFalse(policy.matches("/api/agent", "POST", reader));
        assertFalse(policy.matches("/api/agent/bot/prompt", "GET", reader));
        assertFalse(policy.matches("/api/system/model-providers", "GET", reader));
        assertFalse(policy.matches("/api/scheduled-tasks", "GET", reader));
        assertFalse(policy.matches("/api/user/apikey/apps", "GET", reader));
        assertFalse(
                policy.matches(
                        "/api/system/skills/delete-batch",
                        "POST",
                        with("skills:view", "skills:write")));
        assertTrue(
                policy.matches(
                        "/api/system/skills/delete-batch",
                        "POST",
                        with("skills:view", "skills:delete")));
        assertTrue(
                policy.matches("/api/agent/threads/abc/input-origins", "GET", with("chat:view")));
        assertFalse(
                policy.matches(
                        "/api/dashboard/stats/calls/timeseries", "GET", with("analytics:view")));
        assertFalse(
                policy.matches(
                        "/api/user/apikey/",
                        "POST",
                        with("integration:view", "integration:write")));
    }
}
