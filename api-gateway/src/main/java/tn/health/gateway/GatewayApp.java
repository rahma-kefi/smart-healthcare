package tn.health.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** PARTIE B : API Gateway = point d'entrée unique (routes dans application.yml). */
@SpringBootApplication
public class GatewayApp {
    public static void main(String[] args) { SpringApplication.run(GatewayApp.class, args); }
}
