package tn.health.graphql;

import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.stereotype.Controller;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SERVICE 3 (GraphQL). Chaque méthode annotée est un "résolveur" (cours, chap. 6) :
 *  @QueryMapping = query, @MutationMapping = mutation, @SchemaMapping = champ imbriqué.
 */
@Controller
public class PatientController {

    // ---------- Types (les records correspondent aux types du schéma) ----------
    public enum Risque { FAIBLE, MOYEN, ELEVE }
    public record Alerte(String date, String type, String gravite) {}
    public record Constante(String date, int frequenceCardiaque, int spo2, double temperature) {}
    public record Soin(String date, String acte, String medecin) {}
    // baseFc / baseSpo2 servent uniquement à générer des constantes réalistes (non exposés)
    public record Patient(String id, String nom, int age, String service, String pathologie, Risque risque,
                          int baseFc, int baseSpo2, List<String> traitement, List<Alerte> alertes) {}
    public record Fiche(String id, String patientId, String patientNom, String date, String type, String valeur,
                        String couvertureCnam, String ambulance, int etaMinutes, String statut) {}
    public record FicheInput(String patientId, String type, String valeur, String couvertureCnam,
                             String ambulance, int etaMinutes) {}

    // ---------- Données simulées ----------
    private final Map<String, Patient> patients = new LinkedHashMap<>();
    private final List<Fiche> fiches = new CopyOnWriteArrayList<>();

    public PatientController() {
        patients.put("P001", new Patient("P001", "Ahmed Ben Salah", 58, "Cardiologie", "Hypertension", Risque.ELEVE, 74, 97,
                List.of("Aspirine 100 mg", "Bisoprolol 5 mg"), new ArrayList<>()));
        patients.put("P002", new Patient("P002", "Sonia Mahjoub", 45, "Pneumologie", "Asthme", Risque.MOYEN, 80, 95,
                List.of("Ventoline"), new ArrayList<>()));
        patients.put("P003", new Patient("P003", "Youssef Bouzid", 63, "Endocrinologie", "Diabète", Risque.MOYEN, 70, 98,
                List.of("Metformine 850 mg"), new ArrayList<>()));
        patients.put("P004", new Patient("P004", "Leila Trabelsi", 34, "Médecine générale", "Migraine", Risque.FAIBLE, 68, 99,
                List.of("Paracétamol 1 g"), new ArrayList<>()));
    }

    // ---------- Queries ----------
    @QueryMapping
    public List<Patient> patients(@Argument String service, @Argument String pathologie, @Argument Risque risque) {
        return patients.values().stream()
                .filter(p -> service == null || service.isBlank() || p.service().toLowerCase().contains(service.toLowerCase()))
                .filter(p -> pathologie == null || pathologie.isBlank() || p.pathologie().toLowerCase().contains(pathologie.toLowerCase()))
                .filter(p -> risque == null || p.risque() == risque)
                .toList();
    }

    @QueryMapping
    public Patient patient(@Argument String id) { return patients.get(id); }

    @QueryMapping
    public List<Fiche> fichesIntervention() {
        List<Fiche> r = new ArrayList<>(fiches);
        Collections.reverse(r);   // la plus récente en premier
        return r;
    }

    // ---------- Mutation : créer la fiche d'intervention ----------
    @MutationMapping
    public Fiche creerFiche(@Argument FicheInput input) {
        Patient p = patients.get(input.patientId());
        String nom = p != null ? p.nom() : input.patientId();
        Fiche f = new Fiche("F" + (fiches.size() + 1), input.patientId(), nom, LocalDateTime.now().withNano(0).toString(),
                input.type(), input.valeur(), input.couvertureCnam(), input.ambulance(), input.etaMinutes(), "EN_COURS");
        fiches.add(f);
        if (p != null) p.alertes().add(new Alerte(f.date(), input.type(), "CRITIQUE"));  // enrichit le dossier
        return f;
    }

    // Enrichissement de la fiche : le dossier du patient est joint à la demande
    @SchemaMapping(typeName = "FicheIntervention", field = "patient")
    public Patient patientDeLaFiche(Fiche f) { return patients.get(f.patientId()); }

    // ---------- Résolveurs de champs imbriqués (appelés seulement si le client les demande) ----------
    @SchemaMapping(typeName = "Patient")
    public List<Constante> constantes(Patient p, @Argument Integer limit) {
        int n = limit == null ? 7 : Math.min(limit, 30);
        List<Constante> r = new ArrayList<>();
        for (int i = 0; i < n; i++) {   // valeurs pseudo-aléatoires mais stables
            r.add(new Constante(LocalDate.now().minusDays(i).toString(),
                    p.baseFc() + ((i * 7 + 3) % 9) - 4,
                    p.baseSpo2() - (i % 3 == 0 ? 1 : 0),
                    36.6 + ((i * 3) % 5) / 10.0));
        }
        return r;
    }

    @SchemaMapping(typeName = "Patient")
    public List<Soin> historique(Patient p, @Argument Integer limit) {
        List<Soin> tous = List.of(
                new Soin(LocalDate.now().minusDays(10).toString(), "Consultation " + p.service(), "Dr Ben Ali"),
                new Soin(LocalDate.now().minusDays(40).toString(), "Électrocardiogramme", "Dr Ben Ali"),
                new Soin(LocalDate.now().minusDays(90).toString(), "Bilan sanguin", "Dr Gharbi"),
                new Soin(LocalDate.now().minusDays(180).toString(), "Radiologie", "Dr Mansour"));
        return limit == null ? tous : tous.subList(0, Math.min(limit, tous.size()));
    }
}
