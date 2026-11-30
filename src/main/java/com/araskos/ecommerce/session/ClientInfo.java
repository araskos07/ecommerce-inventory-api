package com.araskos.ecommerce.session;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Where a request comes from. Behind the hosting platform's proxy the real address is taken from
 * X-Forwarded-For by Tomcat (server.forward-headers-strategy=native), which only trusts internal proxies.
 */
public record ClientInfo(String ip, String userAgent) {

    public static ClientInfo of(HttpServletRequest request) {
        String agent = request.getHeader("User-Agent");
        if (agent != null && agent.length() > 400) {
            agent = agent.substring(0, 400);
        }
        return new ClientInfo(request.getRemoteAddr(), agent);
    }

    /** "Chrome on macOS", "Safari on iPhone"... A short label for people, not a full parser. */
    public static String device(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "Unknown device";
        }
        String ua = userAgent.toLowerCase(java.util.Locale.ROOT);
        String browser = ua.contains("edg/") ? "Edge"
                : ua.contains("opr/") || ua.contains("opera") ? "Opera"
                : ua.contains("firefox/") ? "Firefox"
                : ua.contains("chrome/") || ua.contains("crios/") ? "Chrome"
                : ua.contains("safari/") ? "Safari"
                : ua.contains("curl") || ua.contains("postman") || ua.contains("httpie") ? "API client"
                : "Browser";
        String system = ua.contains("iphone") ? "iPhone"
                : ua.contains("ipad") ? "iPad"
                : ua.contains("android") ? "Android"
                : ua.contains("windows") ? "Windows"
                : ua.contains("mac os") || ua.contains("macintosh") ? "macOS"
                : ua.contains("linux") ? "Linux"
                : null;
        return system == null ? browser : browser + " on " + system;
    }
}
