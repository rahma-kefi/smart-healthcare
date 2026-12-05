package tn.health.orch;

import java.util.List;

/** Résultat du workflow d'urgence (fiche d'intervention + journal des étapes). */
public record Intervention(String id, String patientId, String patientNom, String type, String valeur,
                           String droits, String urgenceId, String ambulance, int etaMinutes, String statut,
                           List<String> steps, String date, long timestamp) {}
