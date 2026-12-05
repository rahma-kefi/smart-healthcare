package tn.health.orch.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ASSISTANT AGENT : choisit un OUTIL, l'exécute via la Gateway, puis répond.
 *  - Avec ANTHROPIC_API_KEY : un vrai LLM choisit les outils (function calling).
 *  - Sans clé : moteur de règles précis (médecin, date, heure, acte, période...) qui utilise les MÊMES outils.
 * Sécurité : toute action qui modifie des données attend une confirmation explicite (bouton ou "oui").
 */
@Service
public class AssistantService {

    record Pending(String outil, Map<String, Object> args, String description) {}

    private static final Set<String> OUI = Set.of("oui", "yes", "ok", "okay", "d accord", "daccord", "confirme", "je confirme", "y", "نعم", "موافق", "اكيد");
    private static final Set<String> NON = Set.of("non", "no", "nope", "annule", "لا");
    // Mots à ne jamais confondre avec un nom de médecin
    private static final Set<String> MOTS_VIDES = Set.of("libre", "matin", "rendez", "vous", "apres", "midi", "demain", "semaine",
            "prochaine", "disponible", "creneau", "medecin", "docteur", "doctor", "monsieur", "madame", "est", "que", "pour", "avec", "chez", "dans");
    private static final Set<String> TITRES = Set.of("dr", "docteur", "doctor", "mr", "monsieur", "mme", "madame", "دكتور", "طبيب");

    private final Tools tools;
    private final ObjectMapper json = new ObjectMapper();
    private final RestClient anthropic = RestClient.create("https://api.anthropic.com");
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Map<String, List<Map<String, Object>>> historique = new ConcurrentHashMap<>();
    @Value("${llm.api-key}") private String apiKey;
    @Value("${llm.model}") private String model;

    public AssistantService(Tools tools) { this.tools = tools; }

    // =============== Message du patient ===============
    public Map<String, Object> chat(String token, String patientId, String message, String lang) {
        String n = norm(message);
        // Un simple "oui" / "non" répond à la confirmation en attente
        if (pending.containsKey(patientId)) {
            if (OUI.contains(n)) return confirmer(token, patientId, true, lang);
            if (NON.contains(n)) return confirmer(token, patientId, false, lang);
        }
        pending.remove(patientId);
        List<String> utilises = new ArrayList<>();
        String reply = apiKey.isBlank() ? modeRegles(token, patientId, n, lang, utilises)
                                        : modeLlm(token, patientId, message, lang, utilises);
        return reponse(reply, utilises, patientId);
    }

    // =============== Confirmation ===============
    public Map<String, Object> confirmer(String token, String patientId, boolean accepte, String lang) {
        Pending p = pending.remove(patientId);
        if (p == null) return reponse(tr(lang, "Il n'y a aucune action à confirmer.", "There is nothing to confirm.", "لا يوجد ما يجب تأكيده."), List.of(), patientId);
        if (!accepte) return reponse(tr(lang, "D'accord, c'est annulé.", "Okay, cancelled.", "حسنًا، تم الإلغاء."), List.of(), patientId);
        try {
            tools.executer(p.outil(), p.args(), token, patientId);
            String fait = p.outil().equals("reserver_rendez_vous")
                    ? tr(lang, "Rendez-vous réservé : ", "Appointment booked: ", "تم حجز الموعد: ")
                    : tr(lang, "Rendez-vous annulé : ", "Appointment cancelled: ", "تم إلغاء الموعد: ");
            return reponse(fait + p.description(), List.of(p.outil()), patientId);
        } catch (Exception e) {
            return reponse(tr(lang, "L'action a échoué : ", "The action failed: ", "فشل الإجراء: ") + e.getMessage(), List.of(), patientId);
        }
    }

    private Map<String, Object> reponse(String reply, List<String> outils, String patientId) {
        Pending p = pending.get(patientId);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("reply", reply);
        r.put("tools", outils);
        r.put("pending", p == null ? null : p.description());
        return r;
    }

    // =====================================================================
    // MODE RÈGLES (sans clé API)
    // =====================================================================
    @SuppressWarnings("unchecked")
    private String modeRegles(String token, String pid, String m, String lang, List<String> utilises) {
        try {
            if (has(m, "annul", "cancel", "supprim", "الغ")) return annuler(token, pid, m, lang, utilises);
            if (has(m, "capteur", "sensor", "bracelet", "batterie", "جهاز")) return capteur(token, pid, lang, utilises);
            if (has(m, "rembours", "cnam", "prise en charge", "couvert", "covered", "refund", "assurance", "تعويض", "تامين")) return remboursement(token, pid, m, lang, utilises);
            if (has(m, "constante", "vital", "cardiaque", "coeur", "frequence", "pouls", "spo2", "oxygene", "temperature", "heart", "pulse", "نبض", "مؤشر")) return constantes(token, pid, m, lang, utilises);
            if (has(m, "mes rendez", "mon rendez", "prochain rendez", "mes rdv", "mon rdv", "my appointment", "مواعيدي")
                    && !has(m, "prendre", "reserv", "book")) return mesRdv(token, pid, lang, utilises);
            if (has(m, "rendez", "rdv", "appointment", "creneau", "libre", "disponib", "dispo", "free", "available", "book", "reserv", "prendre", "موعد", "حجز"))
                return creneaux(token, pid, m, lang, utilises);
            if (has(m, "ordonnance", "medicament", "prescription", "traitement", "comprime", "pilule", "prochaine prise", "medication", "دواء", "وصفة"))
                return ordonnances(token, pid, m, lang, utilises);
        } catch (Exception e) {
            return tr(lang, "Erreur : ", "Error: ", "خطأ: ") + e.getMessage();
        }
        return tr(lang,
            "Je n'ai pas compris. Exemples :\n- « Dr Gharbi est libre demain à 10h30 ? »\n- « Prends-moi un rendez-vous avec un cardiologue la semaine prochaine »\n- « Une consultation chez le cardiologue est-elle remboursée ? »\n- « Comment vont mes constantes cette semaine ? »\n- « Mon capteur est-il connecté ? »\n- « Quelle est ma prochaine prise de médicament ? »",
            "I did not understand. Examples:\n- \"Is Dr Gharbi free tomorrow at 10:30?\"\n- \"Book me a cardiologist next week\"\n- \"Is a cardiology consultation reimbursed?\"\n- \"How are my vitals this week?\"\n- \"Is my sensor connected?\"\n- \"When is my next medication?\"",
            "لم أفهم. أمثلة:\n- «هل الدكتور غربي متاح غدًا؟»\n- «احجز لي موعدًا عند طبيب القلب الأسبوع القادم»\n- «هل استشارة طبيب القلب معوّضة؟»\n- «كيف مؤشراتي هذا الأسبوع؟»\n- «هل جهازي متصل؟»");
    }

    // ---------- Disponibilités / réservation (médecin, date, heure, spécialité) ----------
    @SuppressWarnings("unchecked")
    private String creneaux(String token, String pid, String m, String lang, List<String> utilises) {
        utilises.add("rechercher_creneaux");
        List<Map<String, Object>> tous = tools.tousLesCreneaux(token, "");
        List<String> noms = tous.stream().map(s -> String.valueOf(s.get("medecin"))).distinct().sorted().toList();

        String med = trouverMedecin(m, noms);
        if (med == null) {
            String inconnu = nomApresTitre(m);
            if (inconnu != null) return tr(lang, "Je ne trouve pas de médecin nommé « " + inconnu + " ». Médecins disponibles : " + String.join(", ", noms) + ".",
                    "I cannot find a doctor named \"" + inconnu + "\". Available doctors: " + String.join(", ", noms) + ".",
                    "لا أجد طبيبًا باسم «" + inconnu + "». الأطباء: " + String.join(", ", noms) + ".");
        }
        String spec = med == null ? specialite(m) : "";
        LocalDate[] plage = plage(m);
        String heure = heure(m);

        List<Map<String, Object>> base = tous.stream()
                .filter(s -> med == null || med.equals(s.get("medecin")))
                .filter(s -> spec.isEmpty() || spec.equals(s.get("specialite"))).toList();
        List<Map<String, Object>> exact = base.stream()
                .filter(s -> dansPlage(s, plage)).filter(s -> heure == null || heure.equals(heureDe(s))).toList();

        String qui = med != null ? med : spec.isEmpty() ? tr(lang, "un médecin", "a doctor", "طبيب") : spec;
        String quand = decrireQuand(plage, heure, lang);
        boolean reserver = has(m, "reserv", "prend", "prendre", "book", "fixe", "programm", "حجز");

        List<Map<String, Object>> propositions;
        String intro;
        if (!exact.isEmpty()) {
            propositions = exact.stream().limit(3).toList();
            intro = reserver
                ? tr(lang, "Je peux réserver " + qui + quand + " :", "I can book " + qui + quand + ":", "يمكنني حجز " + qui + quand + ":")
                : tr(lang, "Oui, " + qui + " est libre" + quand + " :", "Yes, " + qui + " is free" + quand + ":", "نعم، " + qui + " متاح" + quand + ":");
        } else {
            List<Map<String, Object>> proches = new ArrayList<>(base.stream().filter(s -> dansPlage(s, plage)).toList());
            boolean horsPlage = proches.isEmpty() && plage != null;
            if (horsPlage) proches = new ArrayList<>(base);
            if (proches.isEmpty()) return tr(lang, "Aucun créneau libre pour " + qui + ".", "No free slot for " + qui + ".", "لا توجد مواعيد شاغرة لـ " + qui + ".");
            final int cible = heure == null ? 0 : minutes(heure);
            proches.sort(Comparator.comparing((Map<String, Object> s) -> String.valueOf(s.get("date")).substring(0, 10))
                    .thenComparingInt(s -> heure == null ? 0 : Math.abs(minutes(heureDe(s)) - cible)));
            propositions = proches.stream().limit(3).toList();
            intro = tr(lang, "Non, " + qui + " n'a pas de créneau libre" + quand + ". Créneaux les plus proches :",
                    "No, " + qui + " has no free slot" + quand + ". Closest slots:", "لا، لا يوجد موعد شاغر لـ " + qui + quand + ". أقرب المواعيد:");
        }
        StringBuilder sb = new StringBuilder(intro);
        for (Map<String, Object> s : propositions) sb.append("\n- ").append(joli(s, lang));
        Map<String, Object> premier = propositions.get(0);
        pending.put(pid, new Pending("reserver_rendez_vous", Map.of("slot_id", premier.get("id")), joli(premier, lang)));
        sb.append("\n").append(tr(lang, "Voulez-vous réserver le premier (" + joli(premier, lang) + ") ? Répondez « oui » ou cliquez sur Confirmer.",
                "Do you want to book the first one (" + joli(premier, lang) + ")? Reply \"yes\" or click Confirm.",
                "هل تريد حجز الأول (" + joli(premier, lang) + ")؟ أجب «نعم» أو اضغط تأكيد."));
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private String mesRdv(String token, String pid, String lang, List<String> utilises) {
        utilises.add("mes_rendez_vous");
        List<Map<String, Object>> mine = (List<Map<String, Object>>) tools.executer("mes_rendez_vous", Map.of(), token, pid);
        if (mine.isEmpty()) return tr(lang, "Vous n'avez aucun rendez-vous.", "You have no appointment.", "ليس لديك مواعيد.");
        StringBuilder sb = new StringBuilder(tr(lang, "Vos rendez-vous :", "Your appointments:", "مواعيدك:"));
        for (Map<String, Object> a : mine) sb.append("\n- ").append(joli(a, lang));
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private String annuler(String token, String pid, String m, String lang, List<String> utilises) {
        utilises.add("mes_rendez_vous");
        List<Map<String, Object>> mine = (List<Map<String, Object>>) tools.executer("mes_rendez_vous", Map.of(), token, pid);
        if (mine.isEmpty()) return tr(lang, "Vous n'avez aucun rendez-vous à annuler.", "You have no appointment to cancel.", "ليس لديك مواعيد لإلغائها.");
        String med = trouverMedecin(m, mine.stream().map(a -> String.valueOf(a.get("medecin"))).distinct().toList());
        LocalDate[] plage = plage(m);
        List<Map<String, Object>> cibles = mine.stream()
                .filter(a -> med == null || med.equals(a.get("medecin"))).filter(a -> dansPlage(a, plage)).toList();
        if (cibles.isEmpty()) return tr(lang, "Aucun de vos rendez-vous ne correspond à votre demande.", "None of your appointments matches.", "لا يوجد موعد مطابق لطلبك.");
        if (cibles.size() > 1) {
            StringBuilder sb = new StringBuilder(tr(lang, "Vous avez plusieurs rendez-vous. Précisez le médecin ou la date :", "You have several appointments. Specify the doctor or the date:", "لديك عدة مواعيد. حدد الطبيب أو التاريخ:"));
            for (Map<String, Object> a : cibles) sb.append("\n- ").append(joli(a, lang));
            return sb.toString();
        }
        Map<String, Object> a = cibles.get(0);
        pending.put(pid, new Pending("annuler_rendez_vous", Map.of("appointment_id", a.get("id")), joli(a, lang)));
        return tr(lang, "Annuler ce rendez-vous : " + joli(a, lang) + " ? Répondez « oui » ou cliquez sur Confirmer.",
                "Cancel this appointment: " + joli(a, lang) + "? Reply \"yes\" or click Confirm.", "إلغاء هذا الموعد: " + joli(a, lang) + "؟ أجب «نعم» أو اضغط تأكيد.");
    }

    // ---------- Remboursement CNAM (SOAP) ----------
    @SuppressWarnings("unchecked")
    private String remboursement(String token, String pid, String m, String lang, List<String> utilises) {
        String code = has(m, "radio", "scanner", "irm", "echograph") ? "Z"
                : has(m, "ecg", "electrocardio") ? "ECG"
                : has(m, "ambulance", "transport") ? "AMB"
                : has(m, "chirurg", "operation", "intervention") ? "K"
                : has(m, "cardio", "dermato", "pneumo", "specialiste", "spécialiste") ? "CS" : "C";
        utilises.add("verifier_remboursement");
        Map<String, Object> r = (Map<String, Object>) tools.executer("verifier_remboursement", Map.of("code_acte", code), token, pid);
        if (!"true".equals(String.valueOf(r.get("droitsOuverts"))))
            return tr(lang, "Non, l'acte " + code + " n'est pas pris en charge : " + r.get("message") + ".",
                    "No, act " + code + " is not covered: " + r.get("message") + ".", "لا، العمل " + code + " غير مغطى: " + r.get("message") + ".");
        int taux = Integer.parseInt(String.valueOf(r.get("tauxRemboursement")));
        return tr(lang, "Oui : " + r.get("libelle") + " (" + code + ") est pris en charge à " + taux + "% par la CNAM. Reste à votre charge : " + (100 - taux) + "%.",
                "Yes: " + r.get("libelle") + " (" + code + ") is covered at " + taux + "% by CNAM. Remaining cost to you: " + (100 - taux) + "%.",
                "نعم: " + r.get("libelle") + " (" + code + ") مغطى بنسبة " + taux + "% من الصندوق. المتبقي عليك: " + (100 - taux) + "%.");
    }

    // ---------- Constantes vitales (GraphQL) ----------
    @SuppressWarnings("unchecked")
    private String constantes(String token, String pid, String m, String lang, List<String> utilises) {
        int jours = has(m, "aujourd", "today", "اليوم") ? 1 : has(m, "mois", "month", "شهر") ? 30 : 7;
        utilises.add("mes_constantes");
        Map<String, Object> p = (Map<String, Object>) tools.executer("mes_constantes", Map.of("jours", jours), token, pid);
        List<Map<String, Object>> c = (List<Map<String, Object>>) p.get("constantes");
        int[] fc = c.stream().mapToInt(x -> ((Number) x.get("frequenceCardiaque")).intValue()).toArray();
        int[] sp = c.stream().mapToInt(x -> ((Number) x.get("spo2")).intValue()).toArray();
        double temp = c.stream().mapToDouble(x -> ((Number) x.get("temperature")).doubleValue()).average().orElse(0);
        double fcMoy = Arrays.stream(fc).average().orElse(0), spMoy = Arrays.stream(sp).average().orElse(0);
        int fcMin = Arrays.stream(fc).min().orElse(0), fcMax = Arrays.stream(fc).max().orElse(0), spMin = Arrays.stream(sp).min().orElse(0);
        boolean normal = fcMin >= 60 && fcMax <= 100 && spMin >= 95;
        String duree = jours == 1 ? tr(lang, "aujourd'hui", "today", "اليوم") : tr(lang, "sur " + jours + " jours", "over " + jours + " days", "خلال " + jours + " يوم");
        return tr(lang,
            "Constantes " + duree + " : fréquence cardiaque moyenne " + Math.round(fcMoy) + " bpm (min " + fcMin + ", max " + fcMax + "), SpO2 moyenne " + Math.round(spMoy) + "% (min " + spMin + "%), température moyenne " + String.format(Locale.ROOT, "%.1f", temp) + " °C. "
                + (normal ? "Toutes les valeurs sont dans les plages usuelles (FC 60-100 bpm, SpO2 au moins 95%)." : "Certaines valeurs sortent des plages usuelles (FC 60-100 bpm, SpO2 au moins 95%) : parlez-en à votre médecin."),
            "Vitals " + duree + ": average heart rate " + Math.round(fcMoy) + " bpm (min " + fcMin + ", max " + fcMax + "), average SpO2 " + Math.round(spMoy) + "% (min " + spMin + "%), average temperature " + String.format(Locale.ROOT, "%.1f", temp) + " C. "
                + (normal ? "All values are within usual ranges." : "Some values are outside usual ranges: talk to your doctor."),
            "المؤشرات " + duree + ": متوسط النبض " + Math.round(fcMoy) + " (من " + fcMin + " إلى " + fcMax + ")، متوسط الأكسجين " + Math.round(spMoy) + "%، متوسط الحرارة " + String.format(Locale.ROOT, "%.1f", temp) + ". "
                + (normal ? "كل القيم ضمن المعدلات العادية." : "بعض القيم خارج المعدلات: استشر طبيبك."));
    }

    // ---------- Capteur (gRPC) ----------
    @SuppressWarnings("unchecked")
    private String capteur(String token, String pid, String lang, List<String> utilises) {
        utilises.add("etat_capteur");
        Map<String, Object> r = (Map<String, Object>) tools.executer("etat_capteur", Map.of(), token, pid);
        if (!Boolean.TRUE.equals(r.get("connecte")))
            return tr(lang, "Votre capteur est déconnecté : aucune mesure reçue depuis plus de 5 secondes.", "Your sensor is disconnected: no measurement received for over 5 seconds.", "جهازك غير متصل: لا توجد قياسات منذ أكثر من 5 ثوان.");
        return tr(lang, "Votre capteur est connecté. Dernière mesure : " + r.get("frequenceCardiaque") + " bpm, SpO2 " + r.get("spo2") + "%, " + String.format(Locale.ROOT, "%.1f", ((Number) r.get("temperature")).doubleValue()) + " °C.",
                "Your sensor is connected. Last measurement: " + r.get("frequenceCardiaque") + " bpm, SpO2 " + r.get("spo2") + "%.",
                "جهازك متصل. آخر قياس: نبض " + r.get("frequenceCardiaque") + "، أكسجين " + r.get("spo2") + "%.");
    }

    // ---------- Ordonnances / prochaine prise (REST) ----------
    @SuppressWarnings("unchecked")
    private String ordonnances(String token, String pid, String m, String lang, List<String> utilises) {
        utilises.add("mes_ordonnances");
        List<Map<String, Object>> l = (List<Map<String, Object>>) tools.executer("mes_ordonnances", Map.of(), token, pid);
        if (l.isEmpty()) return tr(lang, "Vous n'avez aucune ordonnance.", "You have no prescription.", "ليس لديك وصفات.");
        if (has(m, "prochaine", "quand", "next", "heure")) {
            LocalTime now = LocalTime.now();
            String meilleure = null, med = null, premiere = null, premiereMed = null;
            for (Map<String, Object> p : l) for (String h : (List<String>) p.get("heures")) {
                if (premiere == null || h.compareTo(premiere) < 0) { premiere = h; premiereMed = String.valueOf(p.get("medicament")); }
                if (h.compareTo(now.toString().substring(0, 5)) >= 0 && (meilleure == null || h.compareTo(meilleure) < 0)) { meilleure = h; med = String.valueOf(p.get("medicament")); }
            }
            return meilleure != null
                ? tr(lang, "Prochaine prise : " + med + " à " + meilleure + ".", "Next dose: " + med + " at " + meilleure + ".", "الجرعة القادمة: " + med + " الساعة " + meilleure + ".")
                : tr(lang, "Plus de prise aujourd'hui. Prochaine : " + premiereMed + " demain à " + premiere + ".", "No more doses today. Next: " + premiereMed + " tomorrow at " + premiere + ".", "لا جرعات اليوم. القادمة: " + premiereMed + " غدًا الساعة " + premiere + ".");
        }
        StringBuilder sb = new StringBuilder(tr(lang, "Vos médicaments :", "Your medications:", "أدويتك:"));
        for (Map<String, Object> p : l) sb.append("\n- ").append(p.get("medicament")).append(" : ").append(p.get("posologie")).append(" (").append(String.join(", ", (List<String>) p.get("heures"))).append(")");
        return sb.toString();
    }

    // =====================================================================
    // Outils d'analyse du texte
    // =====================================================================
    // Trouve un médecin même mal orthographié (distance de Levenshtein)
    private String trouverMedecin(String m, List<String> noms) {
        String[] tok = m.split(" ");
        List<String> candidats = new ArrayList<>();
        for (int i = 0; i < tok.length; i++) { candidats.add(tok[i]); if (i + 1 < tok.length) candidats.add(tok[i] + tok[i + 1]); }
        String meilleur = null; int dMin = Integer.MAX_VALUE; boolean egalite = false;
        for (String nom : noms) {
            String cle = norm(nom).replace("dr ", "").replace(" ", "");   // "Dr Ben Ali" -> "benali"
            for (String c : candidats) {
                if (c.length() < 4 || MOTS_VIDES.contains(c) || Character.isDigit(c.charAt(0))) continue;
                int d = levenshtein(c, cle);
                int seuil = Math.max(1, (int) Math.round(Math.max(c.length(), cle.length()) * 0.45));
                if (d > seuil) continue;
                if (d < dMin) { dMin = d; meilleur = nom; egalite = false; }
                else if (d == dMin && !nom.equals(meilleur)) egalite = true;
            }
        }
        return egalite ? null : meilleur;
    }

    private String nomApresTitre(String m) {
        String[] tok = m.split(" ");
        for (int i = 0; i + 1 < tok.length; i++) if (TITRES.contains(tok[i]) && !MOTS_VIDES.contains(tok[i + 1])) return tok[i + 1];
        return null;
    }

    private String specialite(String m) {
        if (has(m, "cardio", "قلب")) return "cardiologie";
        if (has(m, "derma", "peau", "جلد")) return "dermatologie";
        if (has(m, "pneumo", "poumon", "رئة")) return "pneumologie";
        if (has(m, "generaliste", "general", "famille", "عام")) return "generaliste";
        return "";
    }

    // Dates : demain, lundi, 2026-12-08, 08/12, semaine prochaine...
    private LocalDate[] plage(String m) {
        LocalDate today = LocalDate.now();
        Matcher iso = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})").matcher(m);
        if (iso.find()) { LocalDate d = LocalDate.parse(iso.group()); return new LocalDate[]{d, d}; }
        Matcher dm = Pattern.compile("\\b(\\d{1,2})/(\\d{1,2})\\b").matcher(m);
        if (dm.find()) {
            try {
                LocalDate d = LocalDate.of(today.getYear(), Integer.parseInt(dm.group(2)), Integer.parseInt(dm.group(1)));
                if (d.isBefore(today)) d = d.plusYears(1);
                return new LocalDate[]{d, d};
            } catch (Exception ignored) { }
        }
        if (has(m, "apres demain", "after tomorrow")) return new LocalDate[]{today.plusDays(2), today.plusDays(2)};
        if (has(m, "demain", "tomorrow", "غدا")) return new LocalDate[]{today.plusDays(1), today.plusDays(1)};
        if (has(m, "aujourd", "today", "اليوم")) return new LocalDate[]{today, today};
        if (has(m, "semaine prochaine", "next week", "الاسبوع القادم")) {
            LocalDate lundi = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            return new LocalDate[]{lundi, lundi.plusDays(4)};
        }
        if (has(m, "cette semaine", "this week")) return new LocalDate[]{today, today.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY))};
        String[][] jours = {{"lundi", "monday"}, {"mardi", "tuesday"}, {"mercredi", "wednesday"}, {"jeudi", "thursday"}, {"vendredi", "friday"}};
        for (int i = 0; i < jours.length; i++)
            if (has(m, jours[i])) { LocalDate d = today.with(TemporalAdjusters.next(DayOfWeek.of(i + 1))); return new LocalDate[]{d, d}; }
        return null;
    }

    // Heure : 10h, 10h30, 10:30, "14 heures"
    private String heure(String m) {
        Matcher h = Pattern.compile("\\b(\\d{1,2})\\s*(?:h|:|heures?)\\s*(\\d{2})?").matcher(m);
        if (!h.find()) return null;
        int hh = Integer.parseInt(h.group(1)), mm = h.group(2) == null ? 0 : Integer.parseInt(h.group(2));
        if (hh > 23 || mm > 59) return null;
        if (hh < 12 && has(m, "apres midi", "apresmidi", "pm", "afternoon")) hh += 12;
        return String.format("%02d:%02d", hh, mm);
    }

    private boolean dansPlage(Map<String, Object> s, LocalDate[] plage) {
        if (plage == null) return true;
        LocalDate d = LocalDate.parse(String.valueOf(s.get("date")).substring(0, 10));
        return !d.isBefore(plage[0]) && !d.isAfter(plage[1]);
    }
    private String heureDe(Map<String, Object> s) { return String.valueOf(s.get("date")).substring(11); }
    private int minutes(String hhmm) { return Integer.parseInt(hhmm.substring(0, 2)) * 60 + Integer.parseInt(hhmm.substring(3, 5)); }

    private String decrireQuand(LocalDate[] plage, String heure, String lang) {
        String s = "";
        if (plage != null) s += plage[0].equals(plage[1])
                ? tr(lang, " le ", " on ", " بتاريخ ") + plage[0].format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale(lang)))
                : tr(lang, " du ", " from ", " من ") + plage[0] + tr(lang, " au ", " to ", " إلى ") + plage[1];
        if (heure != null) s += tr(lang, " à ", " at ", " الساعة ") + heure;
        return s;
    }

    // Affichage d'un créneau ou d'un rendez-vous : "Dr Gharbi (generaliste) - mardi 8 décembre à 10:30"
    private String joli(Map<String, Object> s, String lang) {
        LocalDateTime dt = LocalDateTime.parse(String.valueOf(s.get("date")).replace(' ', 'T'));
        return s.get("medecin") + " (" + s.get("specialite") + ") - " + dt.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale(lang)))
                + " " + tr(lang, "à", "at", "الساعة") + " " + dt.format(DateTimeFormatter.ofPattern("HH:mm"));
    }
    private Locale locale(String lang) { return lang.equals("ar") ? Locale.forLanguageTag("ar") : lang.equals("en") ? Locale.ENGLISH : Locale.FRENCH; }

    private static String norm(String s) {
        String n = Normalizer.normalize(s.toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.replaceAll("[^\\p{L}\\p{N}:/\\- ]", " ").replaceAll("\\s+", " ").trim();
    }
    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
    private static boolean has(String m, String... mots) { for (String w : mots) if (m.contains(w)) return true; return false; }
    private static String tr(String lang, String fr, String en, String ar) { return lang.equals("ar") ? ar : lang.equals("en") ? en : fr; }

    // =====================================================================
    // MODE LLM (function calling) : un vrai modèle choisit les outils
    // =====================================================================
    @SuppressWarnings("unchecked")
    private String modeLlm(String token, String patientId, String message, String lang, List<String> utilises) {
        String langue = lang.equals("ar") ? "arabe" : lang.equals("en") ? "anglais" : "français";
        String system = "Tu es l'assistant santé du patient " + patientId + ". Réponds en " + langue + ", de façon courte et PRÉCISE (dates, heures, chiffres exacts issus des outils). "
                + "Date du jour : " + LocalDate.now() + ". N'invente jamais : utilise les outils. "
                + "Pour réserver ou annuler, appelle l'outil : le système demandera lui-même la confirmation au patient.";
        List<Map<String, Object>> hist = historique.computeIfAbsent(patientId, k -> new ArrayList<>());
        List<Map<String, Object>> messages = new ArrayList<>(hist);
        messages.add(Map.of("role", "user", "content", message));

        String texteFinal = "";
        try {
            for (int tour = 0; tour < 5; tour++) {
                Map<String, Object> body = Map.of("model", model, "max_tokens", 1024, "system", system,
                        "tools", tools.definitions(), "messages", messages);
                Map<String, Object> resp = anthropic.post().uri("/v1/messages").header("x-api-key", apiKey)
                        .header("anthropic-version", "2023-06-01").contentType(MediaType.APPLICATION_JSON)
                        .body(body).retrieve().body(Map.class);
                List<Map<String, Object>> contenu = (List<Map<String, Object>>) resp.get("content");
                messages.add(Map.of("role", "assistant", "content", contenu));

                StringBuilder texte = new StringBuilder();
                List<Map<String, Object>> resultats = new ArrayList<>();
                for (Map<String, Object> bloc : contenu) {
                    if ("text".equals(bloc.get("type"))) texte.append(bloc.get("text"));
                    if (!"tool_use".equals(bloc.get("type"))) continue;
                    String outil = (String) bloc.get("name");
                    Map<String, Object> args = (Map<String, Object>) bloc.get("input");
                    String sortie;
                    if (Tools.WRITE.contains(outil)) {   // écriture : on NE l'exécute PAS, on demande confirmation
                        pending.put(patientId, new Pending(outil, args, tools.decrire(outil, args, token, patientId)));
                        sortie = "En attente de la confirmation explicite du patient.";
                    } else {
                        utilises.add(outil);
                        sortie = json.writeValueAsString(tools.executer(outil, args, token, patientId));
                    }
                    resultats.add(Map.of("type", "tool_result", "tool_use_id", bloc.get("id"), "content", sortie));
                }
                texteFinal = texte.toString();
                if (resultats.isEmpty()) break;
                if (pending.containsKey(patientId)) {
                    texteFinal = tr(lang, "Je vais effectuer cette action : ", "I am about to do this: ", "سأقوم بهذا الإجراء: ")
                            + pending.get(patientId).description() + tr(lang, ". Confirmez-vous ?", ". Do you confirm?", ". هل تؤكد؟");
                    break;
                }
                messages.add(Map.of("role", "user", "content", resultats));
            }
        } catch (Exception e) {
            return tr(lang, "Erreur de l'assistant : ", "Assistant error: ", "خطأ في المساعد: ") + e.getMessage();
        }
        hist.add(Map.of("role", "user", "content", message));
        hist.add(Map.of("role", "assistant", "content", texteFinal.isBlank() ? "..." : texteFinal));
        while (hist.size() > 12) hist.remove(0);
        return texteFinal;
    }
}
