package tn.health.orch;

import io.grpc.ManagedChannel;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;
import tn.health.grpc.Abonnement;
import tn.health.grpc.Alerte;
import tn.health.grpc.TelemetrieServiceGrpc;

import java.util.Iterator;

/** S'abonne au flux d'alertes gRPC (server streaming) et lance le workflow à chaque alerte. */
@Component
public class GrpcAlertListener {
    private final ManagedChannel channel;
    private final WorkflowService workflow;

    public GrpcAlertListener(ManagedChannel channel, WorkflowService workflow) {
        this.channel = channel;
        this.workflow = workflow;
    }

    @PostConstruct
    void demarrer() {
        Thread t = new Thread(() -> {
            while (true) {                       // reconnexion automatique si le service gRPC tombe
                try {
                    var stub = TelemetrieServiceGrpc.newBlockingStub(channel);
                    Iterator<Alerte> alertes = stub.surveillerAlertes(Abonnement.newBuilder().setClientId("orchestrateur").build());
                    System.out.println("Orchestrateur abonné aux alertes gRPC");
                    while (alertes.hasNext()) {  // bloque jusqu'à la prochaine alerte
                        Alerte a = alertes.next();
                        workflow.traiter(a.getPatientId(), a.getType(), a.getValeur());
                    }
                } catch (Exception e) {
                    System.out.println("gRPC indisponible, nouvelle tentative dans 5 s : " + e.getMessage());
                }
                try { Thread.sleep(5000); } catch (InterruptedException ie) { return; }
            }
        }, "ecoute-alertes");
        t.setDaemon(true);
        t.start();
    }
}
