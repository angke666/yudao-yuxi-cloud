package cn.iocoder.yudao.module.aiplatform.workflow;

import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;
import static org.springframework.util.StringUtils.hasText;

@Component
@Getter
@Setter
@ConfigurationProperties("yudao.ai-review")
public class ReviewSettings {
    private Map<Long, Binding> tenants = Map.of();

    public boolean hasEmployee(long tenant, long employee) {
        var binding = tenants.get(tenant);
        if (binding == null || !binding.configured() || binding.employees() == null) return false;
        var credential = binding.employees().get(employee);
        return credential != null && hasText(credential.key()) && hasText(credential.knowledgeKey());
    }

    public record Binding(
            String version,
            String agent,
            String knowledge,
            String source,
            Map<Long, Credential> employees) {
        public boolean configured() {
            return hasText(version) && hasText(agent) && hasText(knowledge) && hasText(source);
        }
    }

    public record Credential(String key, String knowledgeKey) {}
}
