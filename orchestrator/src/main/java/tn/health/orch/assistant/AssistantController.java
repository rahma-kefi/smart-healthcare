package tn.health.orch.assistant;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/** Endpoints de l'assistant (accessibles via la Gateway : /api/assistant/...). Réservés aux patients. */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {
    private final AssistantService service;
    public AssistantController(AssistantService service) { this.service = service; }

    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestHeader("Authorization") String token,
                                    @RequestHeader(value = "X-Patient-Id", defaultValue = "") String patientId,
                                    @RequestBody Map<String, String> body) {
        verifier(patientId);
        return service.chat(token, patientId, body.getOrDefault("message", ""), body.getOrDefault("lang", "fr"));
    }

    @PostMapping("/confirm")
    public Map<String, Object> confirm(@RequestHeader("Authorization") String token,
                                       @RequestHeader(value = "X-Patient-Id", defaultValue = "") String patientId,
                                       @RequestBody Map<String, Object> body) {
        verifier(patientId);
        return service.confirmer(token, patientId, Boolean.TRUE.equals(body.get("accepted")), String.valueOf(body.getOrDefault("lang", "fr")));
    }

    private void verifier(String patientId) {
        if (patientId.isBlank()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Réservé aux patients");
    }
}
