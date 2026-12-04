package cn.iocoder.yudao.module.aiplatform.workflow;

import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
@Getter
@Setter
@ConfigurationProperties("yudao.ai-review")
public class ReviewSettings {
    private Map<Long, Binding> tenants = Map.of();

    public record Binding(
            String version,
            String agent,
            String knowledge,
            String source,
            Map<Long, Credential> employees) {}

    public record Credential(String key, String knowledgeKey) {}
}
