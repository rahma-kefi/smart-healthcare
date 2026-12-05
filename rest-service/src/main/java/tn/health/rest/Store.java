package tn.health.rest;

import org.springframework.stereotype.Component;
import tn.health.rest.Models.*;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** "Base de données" en mémoire, remplie au démarrage. */
@Component
public class Store {
    public final Map<Integer, Slot> slots = new ConcurrentHashMap<>();
    public final Map<Integer, Appointment> appointments = new ConcurrentHashMap<>();
    public final Map<String, Patient> patients = new ConcurrentHashMap<>();
    public final List<Prescription> prescriptions = new CopyOnWriteArrayList<>();
    public final List<Ambulance> ambulances = new CopyOnWriteArrayList<>();
    public final Map<String, Urgence> urgences = new ConcurrentHashMap<>();
    private final AtomicInteger appointmentIds = new AtomicInteger(1);

    public int nextAppointmentId() { return appointmentIds.getAndIncrement(); }

    public Store() {
        // Créneaux : 14 prochains jours (hors week-end), 2 créneaux par médecin et par jour
        String[][] medecins = {{"Dr Ben Ali", "cardiologie"}, {"Dr Trabelsi", "dermatologie"},
                {"Dr Gharbi", "generaliste"}, {"Dr Mansour", "pneumologie"}};
        int id = 1;
        for (int j = 1; j <= 14; j++) {
            LocalDate d = LocalDate.now().plusDays(j);
            if (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) continue;
            for (String[] m : medecins) {
                for (String h : new String[]{"09:00", "10:30"}) {
                    slots.put(id, new Slot(id, m[0], m[1], d + " " + h, true));
                    id++;
                }
            }
        }
        // Patients (lat/lng = domicile, utilisé pour la carte d'urgence)
        patients.put("P001", new Patient("P001", "Ahmed Ben Salah", "ahmed@mail.tn", "20111222", "Tunis Centre", 36.8065, 10.1815));
        patients.put("P002", new Patient("P002", "Sonia Mahjoub", "sonia@mail.tn", "20333444", "Ariana", 36.8665, 10.1647));
        patients.put("P003", new Patient("P003", "Youssef Bouzid", "youssef@mail.tn", "20555666", "La Marsa", 36.8782, 10.3247));
        patients.put("P004", new Patient("P004", "Leila Trabelsi", "leila@mail.tn", "20777888", "Ben Arous", 36.7531, 10.2189));
        // Ordonnances
        String today = LocalDate.now().toString();
        prescriptions.add(new Prescription(1, "P001", today, "Dr Ben Ali", "Aspirine 100 mg", "1 comprimé le matin", List.of("08:00")));
        prescriptions.add(new Prescription(2, "P001", today, "Dr Ben Ali", "Bisoprolol 5 mg", "1 comprimé matin et soir", List.of("08:00", "20:00")));
        prescriptions.add(new Prescription(3, "P002", today, "Dr Mansour", "Ventoline", "2 bouffées 3 fois par jour", List.of("08:00", "14:00", "20:00")));
        prescriptions.add(new Prescription(4, "P003", today, "Dr Gharbi", "Metformine 850 mg", "1 comprimé matin et soir", List.of("08:00", "20:00")));
        prescriptions.add(new Prescription(5, "P004", today, "Dr Gharbi", "Paracétamol 1 g", "1 comprimé si douleur", List.of("12:00")));
        // Ambulances
        ambulances.add(new Ambulance("A1", "SAMU Tunis Centre", 36.8002, 10.1858));
        ambulances.add(new Ambulance("A2", "SAMU La Marsa", 36.8850, 10.3300));
        ambulances.add(new Ambulance("A3", "SAMU Ariana", 36.8600, 10.1900));
        ambulances.add(new Ambulance("A4", "SAMU Ben Arous", 36.7531, 10.2189));
    }
}
