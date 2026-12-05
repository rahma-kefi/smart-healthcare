package tn.health.soap;

import jakarta.jws.WebMethod;
import jakarta.jws.WebParam;
import jakarta.jws.WebService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SERVICE 1 (SOAP) : Dossier patient & facturation assurance (CNAM).
 * Simule un système "legacy" : données certifiées, taux de remboursement 80% ou 50%.
 * Approche Bottom/Up du cours : un POJO + @WebService => le WSDL est généré automatiquement.
 */
@WebService(serviceName = "CnamService", targetNamespace = "http://soap.health.tn/")
public class CnamService {

    // ---------- Types échangés (deviennent des types XSD dans le WSDL) ----------
    public static class Droits {
        public boolean droitsOuverts;
        public String idPatient;
        public String codeActe;
        public String libelle;
        public int tauxRemboursement;   // 80 ou 50
        public String vignetteCnam;
        public String message;
    }

    public static class FeuilleDeSoins {
        public String numero;
        public String idPatient;
        public String codeActe;
        public String libelle;
        public double montant;
        public double montantRembourse;
        public double resteACharge;
        public String dateEmission;
        public boolean certifie;
        public String signature;        // empreinte SHA-256 : preuve de certification
    }

    public static class Comparaison {
        public String acteA;
        public int tauxA;
        public String acteB;
        public int tauxB;
        public String meilleureCouverture;
        public String message;
    }

    // ---------- Base de données simulée (en mémoire) ----------
    private record Acte(String libelle, int taux, double tarif) {}
    private record Assure(String nom, String vignette, boolean actif) {}

    // Actes cotés en lettres-clés (inspirés de la nomenclature)
    private static final Map<String, Acte> ACTES = new LinkedHashMap<>();
    private static final Map<String, Assure> ASSURES = new LinkedHashMap<>();
    private static final Map<String, List<FeuilleDeSoins>> HISTORIQUE = new ConcurrentHashMap<>();
    private static final AtomicInteger COMPTEUR = new AtomicInteger(1000);

    static {
        ACTES.put("C", new Acte("Consultation généraliste", 80, 30));
        ACTES.put("CS", new Acte("Consultation spécialiste", 80, 45));
        ACTES.put("ECG", new Acte("Électrocardiogramme", 80, 30));
        ACTES.put("Z", new Acte("Radiologie", 50, 60));
        ACTES.put("K", new Acte("Acte chirurgical", 50, 300));
        ACTES.put("AMB", new Acte("Transport sanitaire urgent", 80, 120));

        ASSURES.put("P001", new Assure("Ahmed Ben Salah", "CNAM-1001", true));
        ASSURES.put("P002", new Assure("Sonia Mahjoub", "CNAM-1002", true));
        ASSURES.put("P003", new Assure("Youssef Bouzid", "CNAM-1003", true));
        ASSURES.put("P004", new Assure("Leila Trabelsi", "CNAM-1004", false)); // droits expirés (cas de test)

        // Historique initial
        for (String id : List.of("P001", "P002", "P003")) {
            creerFeuille(id, "C", 30);
            creerFeuille(id, "ECG", 30);
        }
    }

    // ---------- Opération 1 : vérifier les droits ----------
    @WebMethod(operationName = "verifierDroitsCNAM")
    public Droits verifierDroitsCNAM(@WebParam(name = "idPatient") String idPatient,
                                     @WebParam(name = "codeActe") String codeActe) {
        Droits d = new Droits();
        d.idPatient = idPatient;
        d.codeActe = codeActe;
        Assure a = ASSURES.get(idPatient);
        Acte acte = ACTES.get(codeActe);
        if (a == null) {
            d.message = "Patient inconnu";
        } else if (!a.actif()) {
            d.vignetteCnam = a.vignette();
            d.message = "Droits expirés";
        } else if (acte == null) {
            d.vignetteCnam = a.vignette();
            d.message = "Acte inconnu";
        } else {
            d.droitsOuverts = true;
            d.vignetteCnam = a.vignette();
            d.libelle = acte.libelle();
            d.tauxRemboursement = acte.taux();
            d.message = "Acte pris en charge à " + acte.taux() + "%";
        }
        return d;
    }

    // ---------- Opération 2 : émettre une feuille de soins certifiée ----------
    @WebMethod(operationName = "emettreFeuilleDeSoins")
    public FeuilleDeSoins emettreFeuilleDeSoins(@WebParam(name = "idPatient") String idPatient,
                                                @WebParam(name = "codeActe") String codeActe,
                                                @WebParam(name = "montant") double montant) {
        Droits d = verifierDroitsCNAM(idPatient, codeActe);
        if (!d.droitsOuverts) {
            throw new IllegalArgumentException("Prise en charge refusée : " + d.message);
        }
        return creerFeuille(idPatient, codeActe, montant);
    }

    // ---------- Opération 3 : consulter l'historique certifié ----------
    @WebMethod(operationName = "consulterHistorique")
    public List<FeuilleDeSoins> consulterHistorique(@WebParam(name = "idPatient") String idPatient) {
        return HISTORIQUE.getOrDefault(idPatient, List.of());
    }

    // ---------- Opération 4 : comparer les garanties de deux actes ----------
    @WebMethod(operationName = "comparerGaranties")
    public Comparaison comparerGaranties(@WebParam(name = "idPatient") String idPatient,
                                         @WebParam(name = "acteA") String acteA,
                                         @WebParam(name = "acteB") String acteB) {
        Comparaison c = new Comparaison();
        c.acteA = acteA;
        c.acteB = acteB;
        c.tauxA = ACTES.containsKey(acteA) ? ACTES.get(acteA).taux() : 0;
        c.tauxB = ACTES.containsKey(acteB) ? ACTES.get(acteB).taux() : 0;
        c.meilleureCouverture = c.tauxA >= c.tauxB ? acteA : acteB;
        c.message = acteA + " : " + c.tauxA + "%  /  " + acteB + " : " + c.tauxB + "%";
        return c;
    }

    // ---------- Outil interne (non exposé : méthode privée) ----------
    private static FeuilleDeSoins creerFeuille(String idPatient, String codeActe, double montant) {
        Acte acte = ACTES.get(codeActe);
        FeuilleDeSoins f = new FeuilleDeSoins();
        f.numero = "FS-" + COMPTEUR.incrementAndGet();
        f.idPatient = idPatient;
        f.codeActe = codeActe;
        f.libelle = acte.libelle();
        f.montant = montant;
        f.montantRembourse = Math.round(montant * acte.taux() * 10.0) / 1000.0;
        f.resteACharge = Math.round((montant - f.montantRembourse) * 1000.0) / 1000.0;
        f.dateEmission = LocalDateTime.now().withNano(0).toString();
        f.certifie = true;
        f.signature = sha256(f.numero + idPatient + codeActe + montant);
        HISTORIQUE.computeIfAbsent(idPatient, k -> new CopyOnWriteArrayList<>()).add(f);
        return f;
    }

    private static String sha256(String texte) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(texte.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
