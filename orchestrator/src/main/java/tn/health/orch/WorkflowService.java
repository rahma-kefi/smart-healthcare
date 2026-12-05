package tn.health.orch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * PARTIE A : orchestration du processus métier "prise en charge d'une alerte médicale à domicile".
 *   1. gRPC    : alerte critique reçue (déjà reçue quand cette méthode est appelée)
 *   2. SOAP    : vérification du dossier / de la couverture CNAM
 *   3. REST    : envoi de l'ambulance la plus proche
 *   4. GraphQL : fiche d'intervention visible sur le tableau de bord du médecin
 * Si une étape échoue, on le note et on continue : une urgence ne doit jamais être bloquée.
 */
@Service
public class WorkflowService {

    private final SoapClient soap;
    private final RestClient http = RestClient.create();
    private final List<Intervention> interventions = new CopyOnWriteArrayList<>();
    @Value("${urls.rest}") private String restUrl;
    @Value("${urls.graphql}") private String graphqlUrl;

    public WorkflowService(SoapClient soap) { this.soap = soap; }

    public List<Intervention> interventions() { return interventions; }

    @SuppressWarnings("unchecked")
    public Intervention traiter(String patientId, String type, String valeur) {
        List<String> steps = new ArrayList<>();
        steps.add("1. gRPC : alerte " + type + " (" + valeur + ") reçue pour le patient " + patientId);

        // ---- Étape 2 : SOAP ----
        String droits = "INCONNUS";
        try {
            Map<String, String> r = soap.appeler("verifierDroitsCNAM", SoapClient.params("idPatient", patientId, "codeActe", "AMB")).get(0);
            droits = "true".equals(r.get("droitsOuverts")) ? "OUVERTS (" + r.get("tauxRemboursement") + "%)" : "NON OUVERTS";
            steps.add("2. SOAP : droits CNAM " + droits + " - " + r.get("message"));
        } catch (Exception e) {
            steps.add("2. SOAP : service indisponible (" + e.getMessage() + ")");
        }

        // ---- Étape 3 : REST (profil pour la position GPS, puis envoi de l'ambulance) ----
        String nom = patientId, ambulance = "aucune", urgenceId = "";
        int eta = 0;
        try {
            Map<String, Object> p = http.get().uri(restUrl + "/api/patients/" + patientId).retrieve().body(Map.class);
            nom = (String) p.get("nom");
            Map<String, Object> u = http.post().uri(restUrl + "/api/urgences").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("patientId", patientId, "lat", p.get("lat"), "lng", p.get("lng"), "motif", type))
                    .retrieve().body(Map.class);
            urgenceId = (String) u.get("id");
            ambulance = (String) u.get("ambulance");
            eta = (int) Math.ceil(((Number) u.get("etaSeconds")).doubleValue() / 60.0);
            steps.add("3. REST : ambulance " + ambulance + " dépêchée, arrivée dans ~" + eta + " min");
        } catch (Exception e) {
            steps.add("3. REST : service indisponible (" + e.getMessage() + ")");
        }

        // ---- Étape 4 : GraphQL (mutation creerFiche) ----
        try {
            String query = "mutation($in: FicheInput!){ creerFiche(input:$in){ id } }";
            Map<String, Object> in = Map.of("patientId", patientId, "type", type, "valeur", valeur,
                    "couvertureCnam", droits, "ambulance", ambulance, "etaMinutes", eta);
            Map<String, Object> resp = http.post().uri(graphqlUrl).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("query", query, "variables", Map.of("in", in))).retrieve().body(Map.class);
            if (resp.containsKey("errors")) throw new RuntimeException(String.valueOf(resp.get("errors")));
            steps.add("4. GraphQL : fiche d'intervention créée sur le tableau de bord du médecin");
        } catch (Exception e) {
            steps.add("4. GraphQL : service indisponible (" + e.getMessage() + ")");
        }

        Intervention iv = new Intervention("I" + (interventions.size() + 1), patientId, nom, type, valeur, droits,
                urgenceId, ambulance, eta, "EN_COURS", steps, LocalDateTime.now().withNano(0).toString(), System.currentTimeMillis());
        interventions.add(iv);
        return iv;
    }
}
