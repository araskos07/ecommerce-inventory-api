package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.CrossSiteRequestException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Cross-site request forgery protection for the two endpoints that act on the refresh cookie (refresh and
 * sign-out). The rest of the API takes a bearer token from the Authorization header, which a browser never
 * adds on its own, so it needs no such check.
 * <ol>
 *   <li>The request must carry {@value #HEADER}: {@value #VALUE}. Another site cannot add a custom header to a
 *       cross-origin request without a CORS preflight, and this application answers no preflight.</li>
 *   <li>A browser's {@code Origin} header, when present, must name this host.</li>
 *   <li>A browser's {@code Sec-Fetch-Site} header, when present, must be {@code same-origin}.</li>
 * </ol>
 * The cookie itself is SameSite=Strict, so a cross-site request would not even carry it.
 */
@Component
public class SessionRequestGuard {

    public static final String HEADER = "X-Requested-By";
    public static final String VALUE = "depotly";

    public void check(HttpServletRequest request) {
        if (!VALUE.equals(request.getHeader(HEADER))) {
            throw new CrossSiteRequestException();
        }
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null && !"same-origin".equalsIgnoreCase(site)) {
            throw new CrossSiteRequestException();
        }
        String origin = request.getHeader("Origin");
        if (origin != null && !sameHost(origin, request.getServerName())) {
            throw new CrossSiteRequestException();
        }
    }

    /**
     * Compares host names only: behind a TLS proxy the scheme and port the application sees can differ from
     * the browser's, while a different site always has a different host.
     */
    static boolean sameHost(String origin, String serverName) {
        try {
            String host = new URI(origin).getHost();
            return host != null && serverName != null
                    && host.toLowerCase(Locale.ROOT).equals(serverName.toLowerCase(Locale.ROOT));
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
