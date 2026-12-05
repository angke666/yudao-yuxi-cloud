package cn.iocoder.yudao.module.aiplatform.studio;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

@Service
public class StudioOAuth {
    static final String ROOT = "/api/system/mcp-servers";
    private static final String PREFIX = "ai:studio:oauth:";
    private final StringRedisTemplate redis;
    private final StudioSettings settings;
    private final ObjectMapper json;

    public StudioOAuth(StringRedisTemplate redis, StudioSettings settings, ObjectMapper json) {
        this.redis = redis;
        this.settings = settings;
        this.json = json;
    }

    private static String failed(String phase) {
        org.slf4j.LoggerFactory.getLogger(StudioOAuth.class)
                .info("Studio MCP authorization did not complete at {}", phase);
        return "/ai-studio/mcp?mcp_oauth_error=authorization_failed";
    }

    private record Link(
            long tenant, long employee, String uid, String instance, String cookieDigest) {}

    public static boolean isStart(String path, String method) {
        return method.equals("POST") && path.matches("/api/system/mcp-servers/[^/]+/connection");
    }

    private static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String name(long tenant, long employee) {
        return "eap_mcp_" + tenant + "_" + employee;
    }

    private static String cookie(HttpServletRequest req, String name) {
        if (req.getCookies() != null)
            for (Cookie c : req.getCookies())
                if (name.equals(c.getName()) && c.getValue().matches("[a-zA-Z0-9_-]{43}"))
                    return c.getValue();
        return "";
    }

    public void supply(
            HttpServletRequest req,
            HttpRequest.Builder upstream,
            StudioSettings.Binding binding,
            String path) {
        if (!path.startsWith(ROOT + "/")) return;
        String v = cookie(req, name(binding.tenantId(), binding.employeeId()));
        if (!v.isEmpty()) upstream.header("Cookie", "yuxi_mcp_browser=" + v);
    }

    public void started(
            StudioSettings.Binding b, HttpResponse<?> result, byte[] body, HttpServletResponse out)
            throws IOException {
        String url = json.readTree(body).path("authorization_url").asText();
        var state =
                UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        if (state == null || state.isBlank() || state.length() > 512)
            throw new IOException("Invalid OAuth state");
        String v = "";
        for (String header : result.headers().allValues("Set-Cookie"))
            for (var c : HttpCookie.parse(header))
                if ("yuxi_mcp_browser".equals(c.getName())
                        && c.getValue().matches("[a-zA-Z0-9_-]{43}")) v = c.getValue();
        if (v.isEmpty()) throw new IOException("Missing OAuth browser binding");
        var link =
                new Link(
                        b.tenantId(),
                        b.employeeId(),
                        b.employee().uid(),
                        b.plane().instanceId(),
                        hash(v));
        redis.opsForValue()
                .set(PREFIX + hash(state), json.writeValueAsString(link), Duration.ofMinutes(10));
        out.addHeader(
                "Set-Cookie",
                ResponseCookie.from(name(b.tenantId(), b.employeeId()), v)
                        .httpOnly(true)
                        .secure(settings.isCookieSecure())
                        .sameSite("Lax")
                        .path("/admin-api/ai-platform/studio")
                        .maxAge(Duration.ofMinutes(10))
                        .build()
                        .toString());
    }

    public String callback(HttpServletRequest req, HttpClient client)
            throws IOException, InterruptedException {
        String state = req.getParameter("state");
        if (state == null || state.length() > 512) return failed("request-state");
        String key = PREFIX + hash(state);
        String stored = redis.opsForValue().get(key);
        if (stored == null) return failed("state-record");
        var link = json.readValue(stored, Link.class);
        String v = cookie(req, name(link.tenant, link.employee));
        var plane = settings.getTenants().get(link.tenant);
        if (!hash(v).equals(link.cookieDigest)
                || plane == null
                || !plane.instanceId().equals(link.instance)
                || !plane.employees().containsKey(link.employee)
                || !plane.employees().get(link.employee).uid().equals(link.uid))
            return failed("browser-or-employee");
        if (!stored.equals(redis.opsForValue().getAndDelete(key))) return failed("consumption");
        var uri =
                UriComponentsBuilder.fromUri(plane.origin().resolve(ROOT + "/oauth/callback"))
                        .queryParam("state", state);
        for (String k : new String[] {"code", "error"})
            if (req.getParameter(k) != null) uri.queryParam(k, req.getParameter(k));
        var res =
                client.send(
                        HttpRequest.newBuilder(uri.build().encode().toUri())
                                .timeout(Duration.ofSeconds(30))
                                .header("Cookie", "yuxi_mcp_browser=" + v)
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.discarding());
        if (res.statusCode() != 302) return failed("engine-status");
        var dest = URI.create(res.headers().firstValue("Location").orElse("/"));
        if (dest.isAbsolute()
                || dest.getRawAuthority() != null
                || !"/extensions".equals(dest.getPath())) return failed("engine-location");
        String receipt =
                UriComponentsBuilder.fromUri(dest)
                        .build()
                        .getQueryParams()
                        .getFirst("mcp_oauth_result");
        return receipt != null && receipt.matches("[A-Za-z0-9_.~-]{1,512}")
                ? "/ai-studio/mcp?mcp_oauth_result=" + receipt
                : failed("engine-result");
    }
}
