package tn.health.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Client web : une page HTML/JS qui consomme les services UNIQUEMENT via l'API Gateway. */
@SpringBootApplication
public class WebApp {
    public static void main(String[] args) { SpringApplication.run(WebApp.class, args); }
}
