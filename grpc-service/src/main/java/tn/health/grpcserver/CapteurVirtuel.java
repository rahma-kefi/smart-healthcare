package tn.health.grpcserver;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.stub.StreamObserver;
import tn.health.grpc.*;

import java.util.List;
import java.util.Random;

/**
 * CAPTEUR IoT VIRTUEL : un simple script qui joue le rôle des capteurs portés par les patients.
 * Il ouvre UN flux (client streaming) et envoie une mesure par patient chaque seconde.
 */
public class CapteurVirtuel implements Runnable {
    private final int port;
    private final TelemetrieServiceImpl service;
    private final Random rnd = new Random();

    public CapteurVirtuel(int port, TelemetrieServiceImpl service) { this.port = port; this.service = service; }

    @Override
    public void run() {
        try {
            Thread.sleep(1500);   // laisse le serveur démarrer
            ManagedChannel channel = ManagedChannelBuilder.forAddress("localhost", port).usePlaintext().build();
            var stub = TelemetrieServiceGrpc.newStub(channel);   // stub asynchrone

            StreamObserver<Mesure> flux = stub.envoyerMesures(new StreamObserver<Resume>() {
                @Override public void onNext(Resume r) { System.out.println("Capteur : fin d'envoi, " + r.getMesuresRecues() + " mesures"); }
                @Override public void onError(Throwable t) { System.out.println("Capteur : erreur " + t.getMessage()); }
                @Override public void onCompleted() { }
            });

            int criseAuto = Integer.parseInt(System.getenv().getOrDefault("SIM_CRISE_INTERVAL", "0"));  // secondes, 0 = désactivé
            long tick = 0;
            while (true) {
                for (String id : List.of("P001", "P002", "P003")) {
                    boolean crise = service.crisesDemandees.remove(id)
                            || (criseAuto > 0 && id.equals("P001") && tick > 0 && tick % criseAuto == 0);
                    flux.onNext(mesure(id, crise));
                }
                tick++;
                Thread.sleep(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Valeurs normales (légère variation) ou valeurs de crise
    private Mesure mesure(String id, boolean crise) {
        Mesure.Builder b = Mesure.newBuilder().setPatientId(id).setTimestamp(System.currentTimeMillis())
                .setTemperature(36.5 + rnd.nextDouble() * 0.8);
        if (crise) return b.setFrequenceCardiaque(150).setSpo2(88).build();
        return b.setFrequenceCardiaque(68 + rnd.nextInt(12)).setSpo2(96 + rnd.nextInt(3)).build();
    }
}
