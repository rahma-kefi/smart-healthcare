package tn.health.rest;

import java.util.List;

/** Objets échangés par l'API REST (des "records" Java 17 : simples et immuables). */
public final class Models {
    private Models() {}

    public record Slot(int id, String medecin, String specialite, String date, boolean libre) {
        public Slot avecLibre(boolean l) { return new Slot(id, medecin, specialite, date, l); }
    }
    public record Appointment(int id, String patientId, int slotId, String medecin, String specialite, String date) {}
    public record BookRequest(String patientId, int slotId) {}
    public record MoveRequest(int slotId) {}
    public record Patient(String id, String nom, String email, String telephone, String adresse, double lat, double lng) {}
    public record Prescription(int id, String patientId, String date, String medecin, String medicament,
                               String posologie, List<String> heures) {}
    public record Ambulance(String id, String nom, double lat, double lng) {}
    public record UrgenceRequest(String patientId, double lat, double lng, String motif) {}
    public record Urgence(String id, String patientId, double patientLat, double patientLng, String ambulance,
                          double startLat, double startLng, String motif, long createdAt, long dureeMs) {}
}
