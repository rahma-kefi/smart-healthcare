package tn.health.gateway;

import io.jsonwebtoken.Claims;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Filtre exécuté sur CHAQUE requête :
 *  1. vérifie le JWT ;
 *  2. applique les droits par rôle ;
 *  3. empêche un patient d'accéder aux données d'un autre patient ;
 *  4. transmet l'identité aux services (en-têtes X-User, X-Role, X-Patient-Id).
 */
@Component
public class JwtFilter implements GlobalFilter, Ordered {
    // URL de la forme /api/.../{patientId} : un patient ne peut viser que son propre identifiant
    private static final Pattern CHEMIN_PATIENT =
            Pattern.compile("^/api/(?:rest/patients|orchestrateur/capteur|orchestrateur/simuler-crise)/([^/]+)$");

    private final JwtService jwt;
    public JwtFilter(JwtService jwt) { this.jwt = jwt; }

    @Override
    public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
        ServerHttpRequest req = ex.getRequest();
        String path = req.getURI().getPath();
        if (req.getMethod() == HttpMethod.OPTIONS || path.startsWith("/api/auth/")) return chain.filter(ex);

        String auth = req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith("Bearer ")) return refuser(ex, HttpStatus.UNAUTHORIZED);
        Claims c = jwt.lire(auth.substring(7));
        if (c == null) return refuser(ex, HttpStatus.UNAUTHORIZED);

        String role = c.get("role", String.class);
        String user = c.getSubject();
        String pid = String.valueOf(c.get("patientId"));
        if (!autorise(path, role)) return refuser(ex, HttpStatus.FORBIDDEN);
        if (role.equals("patient") && !sesDonnees(req, path, pid)) return refuser(ex, HttpStatus.FORBIDDEN);

        // On efface d'abord d'éventuels faux en-têtes envoyés par le client, puis on pose les vrais
        ServerHttpRequest r2 = req.mutate().headers(h -> {
            h.remove("X-User"); h.remove("X-Role"); h.remove("X-Patient-Id");
            h.add("X-User", user); h.add("X-Role", role); h.add("X-Patient-Id", pid);
        }).build();
        return chain.filter(ex.mutate().request(r2).build());
    }

    // Droits par rôle
    private boolean autorise(String path, String role) {
        boolean medecinOuAdmin = role.equals("doctor") || role.equals("admin");
        if (path.equals("/api/graphql")) return medecinOuAdmin;   // le patient passe par /orchestrateur/ma-sante
        if (path.startsWith("/api/orchestrateur/interventions") || path.startsWith("/api/orchestrateur/feuille-de-soins"))
            return medecinOuAdmin;
        if (path.startsWith("/api/orchestrateur/services") || path.startsWith("/api/orchestrateur/stats"))
            return role.equals("admin");
        if (path.startsWith("/api/assistant") || path.startsWith("/api/orchestrateur/ma-sante")) return role.equals("patient");
        if (path.equals("/api/rest/stats")) return role.equals("admin");
        if (path.equals("/api/rest/appointments/all") || path.equals("/api/rest/urgences")) return medecinOuAdmin;
        return true;   // les autres routes : tout utilisateur authentifié
    }

    // Un patient ne peut viser que son propre identifiant (paramètre ?patientId= ou fin de chemin)
    private boolean sesDonnees(ServerHttpRequest req, String path, String pid) {
        String q = req.getQueryParams().getFirst("patientId");
        if (q != null && !q.equals(pid)) return false;
        Matcher m = CHEMIN_PATIENT.matcher(path);
        return !m.find() || m.group(1).equals(pid);
    }

    private Mono<Void> refuser(ServerWebExchange ex, HttpStatus status) {
        ex.getResponse().setStatusCode(status);
        return ex.getResponse().setComplete();
    }

    @Override public int getOrder() { return -1; }
}
