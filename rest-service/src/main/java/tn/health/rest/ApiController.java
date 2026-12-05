package tn.health.rest;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tn.health.rest.Models.*;

import java.util.*;

/**
 * SERVICE 2 (REST) : portail patient & rendez-vous.
 * Respecte les règles du cours : URI = ressource, verbes HTTP = actions (CRUD), codes HTTP, JSON.
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final Store s;
    public ApiController(Store s) { this.s = s; }

    // ===== Créneaux & rendez-vous (CRUD) =====
    @Operation(summary = "Lister les créneaux libres (filtre optionnel par spécialité)")
    @GetMapping("/slots")
    public List<Slot> slots(@RequestParam(required = false) String speciality) {
        return s.slots.values().stream()
                .filter(Slot::libre)
                .filter(x -> speciality == null || speciality.isBlank() || x.specialite().equalsIgnoreCase(speciality))
                .sorted(Comparator.comparing(Slot::date))
                .toList();
    }

    @Operation(summary = "Rendez-vous d'un patient")
    @GetMapping("/appointments")
    public List<Appointment> appointments(@RequestParam String patientId) {
        return s.appointments.values().stream()
                .filter(a -> a.patientId().equals(patientId))
                .sorted(Comparator.comparing(Appointment::date)).toList();
    }

    @Operation(summary = "Tous les rendez-vous (médecin / administrateur)")
    @GetMapping("/appointments/all")
    public List<Appointment> allAppointments() {
        return s.appointments.values().stream().sorted(Comparator.comparing(Appointment::date)).toList();
    }

    @Operation(summary = "Prendre un rendez-vous (réserve le créneau)")
    @PostMapping("/appointments")
    @ResponseStatus(HttpStatus.CREATED)
    public synchronized Appointment book(@RequestBody BookRequest r, @RequestHeader(value = "X-Role", defaultValue = "") String role, @RequestHeader(value = "X-Patient-Id", defaultValue = "") String pid) {
        Slot sl = s.slots.get(r.slotId());
        if (sl == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Créneau inconnu");
        if (!sl.libre()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Créneau déjà pris");
        s.slots.put(sl.id(), sl.avecLibre(false));
        Appointment a = new Appointment(s.nextAppointmentId(), role.equals("patient") ? pid : r.patientId(), sl.id(), sl.medecin(), sl.specialite(), sl.date());
        s.appointments.put(a.id(), a);
        return a;
    }

    @Operation(summary = "Modifier un rendez-vous (changer de créneau)")
    @PutMapping("/appointments/{id}")
    public synchronized Appointment move(@PathVariable int id, @RequestBody MoveRequest r, @RequestHeader(value = "X-Role", defaultValue = "") String role, @RequestHeader(value = "X-Patient-Id", defaultValue = "") String pid) {
        Appointment old = s.appointments.get(id);
        if (old == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Rendez-vous inconnu");
        if (role.equals("patient") && !old.patientId().equals(pid)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Rendez-vous d'un autre patient");
        Slot nouveau = s.slots.get(r.slotId());
        if (nouveau == null || !nouveau.libre()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Créneau indisponible");
        s.slots.computeIfPresent(old.slotId(), (k, v) -> v.avecLibre(true));   // libère l'ancien
        s.slots.put(nouveau.id(), nouveau.avecLibre(false));                   // prend le nouveau
        Appointment a = new Appointment(id, old.patientId(), nouveau.id(), nouveau.medecin(), nouveau.specialite(), nouveau.date());
        s.appointments.put(id, a);
        return a;
    }

    @Operation(summary = "Annuler un rendez-vous")
    @DeleteMapping("/appointments/{id}")
    public synchronized Map<String, Object> cancel(@PathVariable int id, @RequestHeader(value = "X-Role", defaultValue = "") String role, @RequestHeader(value = "X-Patient-Id", defaultValue = "") String pid) {
        Appointment a = s.appointments.get(id);
        if (a == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Rendez-vous inconnu");
        if (role.equals("patient") && !a.patientId().equals(pid)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Rendez-vous d'un autre patient");
        s.appointments.remove(id);
        s.slots.computeIfPresent(a.slotId(), (k, v) -> v.avecLibre(true));
        return Map.of("deleted", true, "id", id);
    }

    // ===== Ordonnances =====
    @Operation(summary = "Historique des ordonnances d'un patient")
    @GetMapping("/prescriptions")
    public List<Prescription> prescriptions(@RequestParam String patientId) {
        return s.prescriptions.stream().filter(p -> p.patientId().equals(patientId)).toList();
    }

    // ===== Profil patient =====
    @Operation(summary = "Consulter le profil")
    @GetMapping("/patients/{id}")
    public Patient patient(@PathVariable String id) {
        Patient p = s.patients.get(id);
        if (p == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient inconnu");
        return p;
    }

    @Operation(summary = "Mettre à jour le profil et les coordonnées")
    @PutMapping("/patients/{id}")
    public Patient updatePatient(@PathVariable String id, @RequestBody Patient p) {
        Patient old = patient(id);
        Patient maj = new Patient(id, old.nom(), p.email(), p.telephone(), p.adresse(), old.lat(), old.lng());
        s.patients.put(id, maj);
        return maj;
    }

    // ===== Rappels (médicaments + rendez-vous à venir) =====
    @Operation(summary = "Rappels de prise de médicaments et de rendez-vous")
    @GetMapping("/rappels")
    public List<Map<String, String>> rappels(@RequestParam String patientId) {
        List<Map<String, String>> r = new ArrayList<>();
        for (Prescription p : s.prescriptions) {
            if (!p.patientId().equals(patientId)) continue;
            for (String h : p.heures()) r.add(Map.of("type", "med", "heure", h, "texte", p.medicament()));
        }
        for (Appointment a : appointments(patientId)) {
            r.add(Map.of("type", "rdv", "heure", a.date(), "texte", a.specialite() + " - " + a.medecin()));
        }
        return r;
    }

    // ===== Ambulances & urgences =====
    @Operation(summary = "Liste des ambulances")
    @GetMapping("/ambulances")
    public List<Ambulance> ambulances() { return s.ambulances; }

    @Operation(summary = "Déclencher une urgence : envoie l'ambulance la plus proche")
    @PostMapping("/urgences")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> urgence(@RequestBody UrgenceRequest r) {
        Ambulance proche = Collections.min(s.ambulances,
                Comparator.comparingDouble(a -> distanceKm(a.lat(), a.lng(), r.lat(), r.lng())));
        double km = distanceKm(proche.lat(), proche.lng(), r.lat(), r.lng());
        long duree = (long) Math.max(90, km * 30) * 1000;   // ~30 s/km, minimum 90 s (démo)
        Urgence u = new Urgence("U" + (s.urgences.size() + 1), r.patientId(), r.lat(), r.lng(), proche.nom(),
                proche.lat(), proche.lng(), r.motif(), System.currentTimeMillis(), duree);
        s.urgences.put(u.id(), u);
        return vue(u);
    }

    @Operation(summary = "Suivi d'une urgence (position actuelle de l'ambulance)")
    @GetMapping("/urgences/{id}")
    public Map<String, Object> urgenceById(@PathVariable String id) {
        Urgence u = s.urgences.get(id);
        if (u == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Urgence inconnue");
        return vue(u);
    }

    @GetMapping("/urgences")
    public List<Map<String, Object>> urgences() { return s.urgences.values().stream().map(this::vue).toList(); }

    @Operation(summary = "Statistiques")
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return Map.of("rendezVous", s.appointments.size(),
                "creneauxLibres", s.slots.values().stream().filter(Slot::libre).count(),
                "urgences", s.urgences.size(), "patients", s.patients.size());
    }

    // ---- outils internes ----
    // Position de l'ambulance = interpolation linéaire entre son départ et le patient
    private Map<String, Object> vue(Urgence u) {
        double prog = Math.min(1.0, (System.currentTimeMillis() - u.createdAt()) / (double) u.dureeMs());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id());
        m.put("patientId", u.patientId());
        m.put("patientLat", u.patientLat());
        m.put("patientLng", u.patientLng());
        m.put("ambulance", u.ambulance());
        m.put("currentLat", u.startLat() + (u.patientLat() - u.startLat()) * prog);
        m.put("currentLng", u.startLng() + (u.patientLng() - u.startLng()) * prog);
        m.put("etaSeconds", Math.round((1 - prog) * u.dureeMs() / 1000.0));
        m.put("statut", prog >= 1 ? "ARRIVEE" : "EN_ROUTE");
        return m;
    }

    // Formule de haversine : distance en km entre 2 points GPS
    private static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
