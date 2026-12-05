package tn.health.grpcserver;

import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import tn.health.grpc.*;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SERVICE 4 (gRPC) : implémentation du contrat telemetrie.proto.
 * Hérite de la classe générée (comme dans le cours, chap. 7).
 */
public class TelemetrieServiceImpl extends TelemetrieServiceGrpc.TelemetrieServiceImplBase {

    // Seuils critiques
    static final int FC_MAX = 130, FC_MIN = 40, SPO2_MIN = 90;
    static final long ANTI_SPAM_MS = 60_000;   // une même alerte au plus 1 fois par minute et par patient

    private final Map<String, Mesure> dernieres = new ConcurrentHashMap<>();             // dernière mesure par patient
    private final Set<ServerCallStreamObserver<Alerte>> abonnes = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> derniereAlerte = new ConcurrentHashMap<>();
    public final Set<String> crisesDemandees = ConcurrentHashMap.newKeySet();           // lu par le capteur virtuel

    // ---- Client streaming : le capteur envoie des mesures en continu ----
    @Override
    public StreamObserver<Mesure> envoyerMesures(StreamObserver<Resume> responseObserver) {
        return new StreamObserver<>() {
            int recues = 0, alertes = 0;

            @Override public void onNext(Mesure m) {            // appelée à chaque mesure reçue
                recues++;
                dernieres.put(m.getPatientId(), m);
                if (detecter(m)) alertes++;
            }
            @Override public void onError(Throwable t) { }
            @Override public void onCompleted() {               // le capteur a fini d'envoyer
                responseObserver.onNext(Resume.newBuilder().setMesuresRecues(recues).setAlertesGenerees(alertes).build());
                responseObserver.onCompleted();
            }
        };
    }

    // ---- Server streaming : la connexion reste ouverte, on pousse les alertes ----
    @Override
    public void surveillerAlertes(Abonnement request, StreamObserver<Alerte> responseObserver) {
        ServerCallStreamObserver<Alerte> s = (ServerCallStreamObserver<Alerte>) responseObserver;
        s.setOnCancelHandler(() -> abonnes.remove(s));          // abonné parti : on le retire
        abonnes.add(s);                                         // pas de onCompleted : le flux reste ouvert
    }

    // ---- Unary : état d'un capteur ----
    @Override
    public void obtenirEtatCapteur(CapteurRequest req, StreamObserver<EtatCapteur> responseObserver) {
        Mesure m = dernieres.get(req.getPatientId());
        boolean connecte = m != null && System.currentTimeMillis() - m.getTimestamp() < 5000;
        EtatCapteur.Builder b = EtatCapteur.newBuilder()
                .setPatientId(req.getPatientId()).setConnecte(connecte)
                .setBatterie(60 + Math.abs(req.getPatientId().hashCode()) % 40);
        if (m != null) b.setDerniereMesure(m);
        responseObserver.onNext(b.build());
        responseObserver.onCompleted();
    }

    // ---- Unary (démo) : demande une crise au capteur virtuel ----
    @Override
    public void simulerCrise(CapteurRequest req, StreamObserver<Resume> responseObserver) {
        crisesDemandees.add(req.getPatientId());
        responseObserver.onNext(Resume.newBuilder().build());
        responseObserver.onCompleted();
    }

    // ---- Détection des seuils critiques ----
    private boolean detecter(Mesure m) {
        String type = null, valeur = null;
        if (m.getChute()) { type = "CHUTE"; valeur = "chute détectée"; }
        else if (m.getSpo2() < SPO2_MIN) { type = "DETRESSE_RESPIRATOIRE"; valeur = "SpO2=" + m.getSpo2() + "%"; }
        else if (m.getFrequenceCardiaque() > FC_MAX || m.getFrequenceCardiaque() < FC_MIN) {
            type = "CRISE_CARDIAQUE"; valeur = "FC=" + m.getFrequenceCardiaque() + " bpm";
        }
        if (type == null) return false;

        String cle = m.getPatientId() + type;
        long now = System.currentTimeMillis();
        Long last = derniereAlerte.get(cle);
        if (last != null && now - last < ANTI_SPAM_MS) return false;   // évite d'inonder la centrale
        derniereAlerte.put(cle, now);

        Alerte a = Alerte.newBuilder().setId(UUID.randomUUID().toString()).setPatientId(m.getPatientId())
                .setType(type).setGravite("CRITIQUE").setValeur(valeur).setTimestamp(now).build();
        for (ServerCallStreamObserver<Alerte> s : abonnes) {      // envoi immédiat à tous les abonnés
            try {
                synchronized (s) { s.onNext(a); }
            } catch (Exception e) { abonnes.remove(s); }
        }
        return true;
    }
}
