package tn.health.orch;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class OrchApp {
    public static void main(String[] args) { SpringApplication.run(OrchApp.class, args); }

    /** Canal gRPC partagé vers la centrale de télémétrie. */
    @Bean(destroyMethod = "shutdown")
    ManagedChannel grpcChannel(@Value("${grpc.host}") String host, @Value("${grpc.port}") int port) {
        return ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
    }
}
