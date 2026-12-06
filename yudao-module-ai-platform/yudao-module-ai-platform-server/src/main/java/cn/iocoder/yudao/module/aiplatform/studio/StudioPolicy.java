package cn.iocoder.yudao.module.aiplatform.studio;

import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

@Component
public final class StudioPolicy {
    private record Rule(Pattern path, Map<String, List<String>> methods) {}

    private final List<Rule> rules = new ArrayList<>();
    private final Set<String> sections = new LinkedHashSet<>();
    private static final String PREFIX = "ai-platform:studio:";

    public StudioPolicy(ObjectMapper json) throws IOException {
        JsonNode spec;
        try (var input = new ClassPathResource("studio-policy.json").getInputStream()) {
            spec = json.readTree(input);
        }
        spec.path("menus").fieldNames().forEachRemaining(sections::add);
        for (var route : spec.path("routes")) {
            var parts = route.path("path").asText().split("/");
            var regex = new StringBuilder("^");
            for (String part : parts)
                if (!part.isEmpty()) {
                    regex.append('/');
                    if (part.equals("{path}") || part.equals("{object_path}")) regex.append(".+");
                    else if (part.startsWith("{")) regex.append("[^/]+");
                    else regex.append(Pattern.quote(part));
                }
            var methods = new HashMap<String, List<String>>();
            route.path("methods")
                    .fields()
                    .forEachRemaining(
                            e -> {
                                List<String> grants = new ArrayList<>();
                                e.getValue().forEach(v -> grants.add(v.asText()));
                                methods.put(e.getKey(), List.copyOf(grants));
                            });
            rules.add(new Rule(Pattern.compile(regex + "/?$"), methods));
        }
    }

    public boolean canOpen(String section, SecurityFrameworkService acl) {
        return sections.contains(section) && acl.hasPermission(PREFIX + section + ":view");
    }

    public Set<String> grants(SecurityFrameworkService acl) {
        Set<String> result = new LinkedHashSet<>();
        for (String key : sections)
            if (canOpen(key, acl)) {
                result.add(key + ":view");
                for (String op : List.of("write", "delete", "transfer"))
                    if (acl.hasPermission(PREFIX + key + ":" + op)) result.add(key + ":" + op);
            }
        return result;
    }

    public boolean allows(String raw, String method, SecurityFrameworkService acl) {
        return matches(raw, method, acl::hasPermission);
    }

    public boolean matches(String raw, String method, java.util.function.Predicate<String> check) {
        if (raw.contains("//")
                || raw.indexOf('\\') >= 0
                || raw.indexOf(';') >= 0
                || raw.matches("(?i).*%(?:2[ef]|5c|25|3b|00|0a|0d).*")) return false;
        String path;
        try {
            path = URI.create(raw).getPath();
        } catch (IllegalArgumentException ex) {
            return false;
        }
        if (path == null
                || path.chars().anyMatch(c -> c < 32)
                || Arrays.stream(path.split("/")).anyMatch(s -> s.equals(".") || s.equals("..")))
            return false;
        for (var rule : rules)
            if (rule.path.matcher(path).matches()) {
                for (String permission :
                        rule.methods.getOrDefault(
                                "HEAD".equals(method) ? "GET" : method, List.of())) {
                    String area = permission.substring(0, permission.indexOf(':'));
                    if (permission.endsWith(":transfer")) {
                        String[] segments = path.split("/");
                        if (segments.length != 7
                                || !area.equals(
                                        switch (segments[4]) {
                                            case "agent" -> "agents";
                                            case "skill" -> "skills";
                                            case "knowledge" -> "knowledge";
                                            default -> "";
                                        })) continue;
                    }
                    if (check.test(PREFIX + area + ":view")
                            && (permission.endsWith(":view") || check.test(PREFIX + permission)))
                        return true;
                }
                return false;
            }
        return false;
    }
}
