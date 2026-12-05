package tn.health.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/** Création et vérification des jetons JWT (authentification stateless, cours REST règle n°5). */
@Component
public class JwtService {
    private final SecretKey key;

    public JwtService(@Value("${jwt.secret}") String secret) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String creer(String user, String role, String patientId) {
        return Jwts.builder().subject(user).claim("role", role).claim("patientId", patientId)
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 2 * 3600_000L))   // valable 2 h
                .signWith(key).compact();
    }

    /** Retourne les claims, ou null si le jeton est invalide / expiré. */
    public Claims lire(String token) {
        try {
            return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        } catch (Exception e) {
            return null;
        }
    }
}
