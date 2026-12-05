package tn.health.orch;

import io.grpc.ManagedChannel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tn.health.grpc.CapteurRequest;
import tn.health.grpc.EtatCapteur;
import tn.health.grpc.TelemetrieServiceGrpc;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/**
 * "Pont" HTTP/JSON pour le navigateur : le client web ne parle ni SOAP ni gRPC,
 * donc l'orchestrateur traduit (via la Gateway : /api/orchestrateur/...).
 */
@RestController
@RequestMapping("/api/orchestrateur")
public class OrchestrateurController {

    private final SoapClient soap;
    private final WorkflowService workflow;
    private final ManagedChannel channel;
    private final RestClient http = RestClient.create();
    @Value("${urls.rest}") private String restUrl;
    @Value("${urls.graphql}") private String graphqlUrl;
    @Value("${urls.soap}") private String soapUrl;

    public OrchestrateurController(SoapClient soap, WorkflowService workflow, ManagedChannel channel) {
        this.soap = soap;
        this.workflow = workflow;
        this.channel = channel;
    }

    // ----- gRPC : état du capteur + dernière intervention -----
    @GetMapping("/capteur/{patientId}")
    public Map<String, Object> capteur(@PathVariable String patientId) {
        EtatCapteur e = TelemetrieServiceGrpc.newBlockingStub(channel).withDeadlineAfter(3, TimeUnit.SECONDS)
                .obtenirEtatCapteur(CapteurRequest.newBuilder().setPatientId(patientId).build());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("connecte", e.getConnecte());
        m.put("batterie", e.getBatterie());
        m.put("frequenceCardiaque", e.getDerniereMesure().getFrequenceCardiaque());
        m.put("spo2", e.getDerniereMesure().getSpo2());
        m.put("temperature", e.getDerniereMesure().getTemperature());
        Intervention last = null;
        for (Intervention iv : workflow.interventions()) if (iv.patientId().equals(patientId)) last = iv;
        m.put("derniereIntervention", last);
        return m;
    }

    @PostMapping("/simuler-crise/{patientId}")
    public Map<String, String> simulerCrise(@PathVariable String patientId) {
        TelemetrieServiceGrpc.newBlockingStub(channel).simulerCrise(CapteurRequest.newBuilder().setPatientId(patientId).build());
        return Map.of("status", "crise demandée pour " + patientId);
    }

    // ----- Urgence déclenchée manuellement (bouton SOS) -----
    @PostMapping("/urgence")
    public Intervention urgence(@RequestHeader(value = "X-Role", defaultValue = "") String role,
                                @RequestHeader(value = "X-Patient-Id", defaultValue = "") String monId,
                                @RequestBody Map<String, String> body) {
        // un patient ne peut déclencher que SA propre urgence
        String patientId = role.equals("patient") ? monId : body.getOrDefault("patientId", "");
        if (patientId.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "patientId manquant");
        return workflow.traiter(patientId, "SOS_PATIENT", "bouton SOS");
    }

    @GetMapping("/interventions")
    public List<Intervention> interventions() {
        List<Intervention> l = new ArrayList<>(workflow.interventions());
        Collections.reverse(l);
        return l;
    }

    // ----- SOAP : droits, historique, feuille de soins, comparaison -----
    @GetMapping("/droits")
    public Map<String, String> droits(@RequestParam String patientId, @RequestParam String acte) {
        return soap.appeler("verifierDroitsCNAM", SoapClient.params("idPatient", patientId, "codeActe", acte)).get(0);
    }

    @GetMapping("/historique")
    public List<Map<String, String>> historique(@RequestParam String patientId) {
        return soap.appeler("consulterHistorique", SoapClient.params("idPatient", patientId));
    }

    @PostMapping("/feuille-de-soins")
    public Map<String, String> feuille(@RequestBody Map<String, Object> b) {
        try {
            return soap.appeler("emettreFeuilleDeSoins", SoapClient.params("idPatient", String.valueOf(b.get("patientId")),
                    "codeActe", String.valueOf(b.get("acte")), "montant", String.valueOf(b.get("montant")))).get(0);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    @GetMapping("/comparer")
    public Map<String, String> comparer(@RequestParam String patientId, @RequestParam String a, @RequestParam String b) {
        return soap.appeler("comparerGaranties", SoapClient.params("idPatient", patientId, "acteA", a, "acteB", b)).get(0);
    }

    // ----- GraphQL : dossier du patient connecté (le patient n'appelle jamais GraphQL directement) -----
    @GetMapping("/ma-sante")
    @SuppressWarnings("unchecked")
    public Object maSante(@RequestHeader(value = "X-Patient-Id", defaultValue = "") String pid,
                          @RequestParam(defaultValue = "7") int jours) {
        if (pid.isBlank()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Réservé aux patients");
        String q = "query($id:ID!,$n:Int){ patient(id:$id){ nom age service pathologie risque traitement alertes{date type gravite} "
                + "constantes(limit:$n){date frequenceCardiaque spo2 temperature} } }";
        Map<String, Object> resp = http.post().uri(graphqlUrl).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", q, "variables", Map.of("id", pid, "n", jours))).retrieve().body(Map.class);
        return ((Map<String, Object>) resp.get("data")).get("patient");
    }

    // ----- Admin : état des services + statistiques -----
    @GetMapping("/services")
    @SuppressWarnings("unchecked")
    public Map<String, String> services() {
        Map<String, String> r = new LinkedHashMap<>();
        r.put("SOAP", ping(() -> java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(soapUrl + "?wsdl")).build(),
                java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode() == 200));
        r.put("REST", ping(() -> http.get().uri(restUrl + "/api/stats").retrieve().body(Map.class) != null));
        r.put("GraphQL", ping(() -> http.post().uri(graphqlUrl).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", "{__typename}")).retrieve().body(Map.class) != null));
        r.put("gRPC", ping(() -> TelemetrieServiceGrpc.newBlockingStub(channel).withDeadlineAfter(2, TimeUnit.SECONDS)
                .obtenirEtatCapteur(CapteurRequest.newBuilder().setPatientId("P001").build()) != null));
        return r;
    }

    @GetMapping("/stats")
    @SuppressWarnings("unchecked")
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>(http.get().uri(restUrl + "/api/stats").retrieve().body(Map.class));
        m.put("interventions", workflow.interventions().size());
        return m;
    }

    private String ping(Callable<Boolean> test) {
        try { return Boolean.TRUE.equals(test.call()) ? "UP" : "DOWN"; } catch (Exception e) { return "DOWN"; }
    }
}
