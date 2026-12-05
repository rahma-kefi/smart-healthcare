package tn.health.orch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.*;

/**
 * Client SOAP "à la main" : on construit l'enveloppe XML (comme dans SoapUI), on la POST en HTTP,
 * puis on lit les éléments <return> de la réponse.
 */
@Component
public class SoapClient {
    private static final String NS = "http://soap.health.tn/";
    private final HttpClient http = HttpClient.newHttpClient();
    @Value("${urls.soap}") private String url;

    /** Appelle une opération. params : nom -> valeur (ordre conservé). Retourne un Map par élément <return>. */
    public List<Map<String, String>> appeler(String operation, Map<String, String> params) {
        StringBuilder corps = new StringBuilder();
        params.forEach((k, v) -> corps.append("<").append(k).append(">").append(echapper(v)).append("</").append(k).append(">"));
        String xml = "<soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\" xmlns:tns=\"" + NS + "\">"
                + "<soapenv:Header/><soapenv:Body><tns:" + operation + ">" + corps + "</tns:" + operation + ">"
                + "</soapenv:Body></soapenv:Envelope>";
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "text/xml;charset=UTF-8").header("SOAPAction", "\"\"")
                    .POST(HttpRequest.BodyPublishers.ofString(xml)).build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) throw new RuntimeException("SOAP fault (" + resp.statusCode() + ") " + extraireFaute(resp.body()));
            return lireRetours(resp.body());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Service SOAP injoignable : " + e.getMessage(), e);
        }
    }

    /** Raccourci : construit les paramètres dans l'ordre : params("idPatient","P001","codeActe","C"). */
    public static Map<String, String> params(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    // Parse le XML et transforme chaque <return> en Map(nom du champ -> texte)
    private List<Map<String, String>> lireRetours(String xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);   // sécurité XXE
        Document d = f.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        NodeList rets = d.getElementsByTagNameNS("*", "return");
        List<Map<String, String>> result = new ArrayList<>();
        for (int i = 0; i < rets.getLength(); i++) {
            Map<String, String> m = new LinkedHashMap<>();
            NodeList enfants = rets.item(i).getChildNodes();
            for (int j = 0; j < enfants.getLength(); j++) {
                Node n = enfants.item(j);
                if (n instanceof Element e) m.put(e.getLocalName(), e.getTextContent());
            }
            result.add(m);
        }
        return result;
    }

    private String extraireFaute(String xml) {
        int i = xml.indexOf("<faultstring>");
        int j = xml.indexOf("</faultstring>");
        return i >= 0 && j > i ? xml.substring(i + 13, j) : "";
    }

    private String echapper(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
}
