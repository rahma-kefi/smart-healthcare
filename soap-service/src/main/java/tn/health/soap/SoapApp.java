package tn.health.soap;

import jakarta.xml.ws.Endpoint;

/** Publie le service SOAP avec le mini-serveur JAX-WS (comme dans le cours, chap. 4). */
public class SoapApp {
    public static void main(String[] args) {
        String port = System.getenv().getOrDefault("SOAP_PORT", "8081");
        String url = "http://0.0.0.0:" + port + "/soap/cnam";
        Endpoint.publish(url, new CnamService());
        System.out.println("Service SOAP CNAM démarré. WSDL : http://localhost:" + port + "/soap/cnam?wsdl");
    }
}
