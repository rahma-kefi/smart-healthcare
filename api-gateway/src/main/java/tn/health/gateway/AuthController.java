package tn.health.gateway;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Connexion : vérifie l'utilisateur et renvoie un JWT. (Démo : utilisateurs en dur, mots de passe en clair.) */
@RestController
public class AuthController {
    private record User(String password, String role, String patientId, String nom) {}

    private static final Map<String, User> USERS = Map.of(
            "patient1", new User("patient", "patient", "P001", "Ahmed Ben Salah"),
            "patient2", new User("patient", "patient", "P002", "Sonia Mahjoub"),
            "dr.ben", new User("doctor", "doctor", "", "Dr Ben Ali"),
            "admin", new User("admin", "admin", "", "Administrateur"));

    private final JwtService jwt;
    public AuthController(JwtService jwt) { this.jwt = jwt; }

    @PostMapping("/api/auth/login")
    public ResponseEntity<Map<String, String>> login(@RequestBody Map<String, String> body) {
        String login = body.getOrDefault("username", "");
        User u = USERS.get(login);
        if (u == null || !u.password().equals(body.get("password")))
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "bad credentials"));
        return ResponseEntity.ok(Map.of("token", jwt.creer(login, u.role(), u.patientId()), "role", u.role(),
                "patientId", u.patientId(), "nom", u.nom(), "username", login));
    }
}
