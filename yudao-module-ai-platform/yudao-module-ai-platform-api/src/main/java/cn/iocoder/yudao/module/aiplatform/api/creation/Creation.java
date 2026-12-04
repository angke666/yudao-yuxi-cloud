package cn.iocoder.yudao.module.aiplatform.api.creation;

import java.util.List;
import java.util.UUID;

/** 产品数据契约。作品 ID 对应唯一的 Yuxi 会话，正文取自该会话的最终轮次。 */
public final class Creation {
    private Creation() {}

    public enum Kind { writing, translation, mindmap }

    public record Request(Kind kind, String title, String source, String instructions,
                          String language, String style) {}

    public record Work(UUID id, Kind kind, String title, double createdAt, String status,
                       String content, Long inputTokens, Long outputTokens) {}

    public record Page(List<Work> items, String nextCursor) {}
}
