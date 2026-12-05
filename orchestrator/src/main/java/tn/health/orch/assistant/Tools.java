package tn.health.orch.assistant;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;

/**
 * OUTILS de l'assistant (function calling). Chaque outil appelle un service
 * TOUJOURS VIA LA GATEWAY, avec le token du patient : les droits du patient s'appliquent.
 * Les outils qui modifient des données (WRITE) exigent une confirmation explicite.
 */
@Component
public class Tools {
    public static final Set<String> WRITE = Set.of("reserver_rendez_vous", "annuler_rendez_vous");

    @Value("${urls.gateway}") private String gatewayUrl;
    private RestClient gw;

    @PostConstruct void init() { gw = RestClient.create(gatewayUrl); }

    // ---------- Définition des outils (schéma JSON envoyé au LLM) ----------
    public List<Map<String, Object>> definitions() {
        Map<String, Object> str = Map.of("type", "string");
        return List.of(
            def("rechercher_creneaux", "Cherche les créneaux libres. Tous les filtres sont optionnels. Spécialités : cardiologie, dermatologie, generaliste, pneumologie. Médecins : Dr Ben Ali, Dr Trabelsi, Dr Gharbi, Dr Mansour. Dates au format AAAA-MM-JJ, heure au format HH:mm.",
                Map.of("specialite", str, "medecin", str, "date_debut", str, "date_fin", str, "heure", str), List.of()),
            def("mes_rendez_vous", "Liste les rendez-vous du patient.", Map.of(), List.of()),
            def("reserver_rendez_vous", "Réserve un créneau (nécessite la confirmation du patient).",
                Map.of("slot_id", Map.of("type", "integer")), List.of("slot_id")),
            def("annuler_rendez_vous", "Annule un rendez-vous (nécessite la confirmation du patient).",
                Map.of("appointment_id", Map.of("type", "integer")), List.of("appointment_id")),
            def("verifier_remboursement", "Vérifie la prise en charge CNAM d'un acte : C (consultation généraliste), CS (spécialiste), ECG, Z (radiologie), K (chirurgie), AMB (transport).",
                Map.of("code_acte", str), List.of("code_acte")),
            def("mes_constantes", "Constantes vitales du patient (fréquence cardiaque, SpO2, température) sur N jours.",
                Map.of("jours", Map.of("type", "integer")), List.of()),
            def("mes_ordonnances", "Ordonnances et horaires de prise des médicaments du patient.", Map.of(), List.of()),
            def("etat_capteur", "État du capteur connecté : connexion et dernière mesure.", Map.of(), List.of()));
    }

    private Map<String, Object> def(String name, String desc, Map<String, Object> props, List<String> required) {
        return Map.of("name", name, "description", desc,
                "input_schema", Map.of("type", "object", "properties", props, "required", required));
    }

    // ---------- Exécution ----------
    @SuppressWarnings("unchecked")
    public Object executer(String outil, Map<String, Object> args, String token, String patientId) {
        switch (outil) {
            case "rechercher_creneaux": {
                String med = slug(args.get("medecin")), d1 = txt(args.get("date_debut")), d2 = txt(args.get("date_fin")), h = txt(args.get("heure"));
                return tousLesCreneaux(token, slug(args.get("specialite"))).stream()
                        .filter(s -> med.isEmpty() || slug(s.get("medecin")).contains(med))
                        .filter(s -> d1.isEmpty() || jour(s).compareTo(d1) >= 0)
                        .filter(s -> d2.isEmpty() || jour(s).compareTo(d2) <= 0)
                        .filter(s -> h.isEmpty() || heure(s).equals(h))
                        .limit(8).toList();
            }
            case "mes_rendez_vous":
                return get("/api/rest/appointments?patientId=" + patientId, token);
            case "reserver_rendez_vous":
                return post("/api/rest/appointments", Map.of("patientId", patientId, "slotId", entier(args.get("slot_id"))), token);
            case "annuler_rendez_vous": {
                int id = entier(args.get("appointment_id"));
                boolean aMoi = ((List<Map<String, Object>>) get("/api/rest/appointments?patientId=" + patientId, token))
                        .stream().anyMatch(a -> ((Number) a.get("id")).intValue() == id);   // sécurité : seulement SES rendez-vous
                if (!aMoi) return Map.of("erreur", "Rendez-vous introuvable pour ce patient");
                return gw.delete().uri("/api/rest/appointments/" + id).header("Authorization", token).retrieve().body(Object.class);
            }
            case "verifier_remboursement":
                return get("/api/orchestrateur/droits?patientId=" + patientId + "&acte=" + slug(args.get("code_acte")).toUpperCase(), token);
            case "mes_constantes": {
                int jours = args.get("jours") == null ? 7 : entier(args.get("jours"));
                return get("/api/orchestrateur/ma-sante?jours=" + jours, token);
            }
            case "mes_ordonnances":
                return get("/api/rest/prescriptions?patientId=" + patientId, token);
            case "etat_capteur":
                return get("/api/orchestrateur/capteur/" + patientId, token);
            default:
                return Map.of("erreur", "outil inconnu : " + outil);
        }
    }

    /** Tous les créneaux libres (éventuellement d'une spécialité), triés par date. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> tousLesCreneaux(String token, String specialite) {
        String spec = specialite == null ? "" : specialite;
        return (List<Map<String, Object>>) get("/api/rest/slots" + (spec.isEmpty() ? "" : "?speciality=" + spec), token);
    }

    /** Phrase lisible décrivant une action d'écriture (pour demander la confirmation). */
    @SuppressWarnings("unchecked")
    public String decrire(String outil, Map<String, Object> args, String token, String patientId) {
        if (outil.equals("reserver_rendez_vous")) {
            int id = entier(args.get("slot_id"));
            for (Map<String, Object> s : tousLesCreneaux(token, ""))
                if (((Number) s.get("id")).intValue() == id) return s.get("medecin") + " (" + s.get("specialite") + ") - " + s.get("date");
            return "créneau n°" + id;
        }
        int id = entier(args.get("appointment_id"));
        for (Map<String, Object> a : (List<Map<String, Object>>) get("/api/rest/appointments?patientId=" + patientId, token))
            if (((Number) a.get("id")).intValue() == id) return a.get("medecin") + " (" + a.get("specialite") + ") - " + a.get("date");
        return "rendez-vous n°" + id;
    }

    // ---------- Appels HTTP vers la Gateway avec le token du patient ----------
    private Object get(String path, String token) {
        return gw.get().uri(path).header("Authorization", token).retrieve().body(Object.class);
    }
    private Object post(String path, Object body, String token) {
        return gw.post().uri(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(Object.class);
    }
    private static String jour(Map<String, Object> s) { return String.valueOf(s.get("date")).substring(0, 10); }
    private static String heure(Map<String, Object> s) { return String.valueOf(s.get("date")).substring(11); }
    private static String txt(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
    private static int entier(Object o) { return o instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(o)); }
    // Lettres uniquement : évite toute injection dans l'URL
    private static String slug(Object o) { return o == null ? "" : String.valueOf(o).toLowerCase().replaceAll("[^a-z]", ""); }
}
