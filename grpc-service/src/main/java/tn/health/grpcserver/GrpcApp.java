package tn.health.grpcserver;

import io.grpc.Server;
import io.grpc.ServerBuilder;

/** Démarre le serveur gRPC (centrale de surveillance) + le capteur IoT virtuel. */
public class GrpcApp {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("GRPC_PORT", "9090"));
        TelemetrieServiceImpl service = new TelemetrieServiceImpl();

        Server server = ServerBuilder.forPort(port).addService(service).build().start();
        System.out.println("Serveur gRPC démarré sur le port " + port);

        // Le capteur IoT virtuel n'est qu'un simple script (un thread qui envoie des mesures)
        if (!"0".equals(System.getenv().getOrDefault("SIM_ENABLED", "1"))) {
            Thread t = new Thread(new CapteurVirtuel(port, service), "capteur-virtuel");
            t.setDaemon(true);
            t.start();
        }
        server.awaitTermination();   // bloque le thread principal pour que le serveur ne s'arrête pas
    }
}
