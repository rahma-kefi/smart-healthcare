# Smart Healthcare — plateforme de services interopérables (SOC 2026-2027)

## Architecture
```
Navigateur ──► web-client :3000 ──► API Gateway :8080 (JWT + rôles)
                                      ├─ /api/rest/**         ► rest-service    :8082  (REST, OpenAPI)
                                      ├─ /api/graphql         ► graphql-service :8083  (GraphQL, SDL)
                                      └─ /api/orchestrateur/**, /api/assistant/**
                                                              ► orchestrator    :8084
                                                                 ├─ SOAP  ► soap-service :8081 (WSDL)
                                                                 └─ gRPC  ► grpc-service :9090 (.proto)
                                                                            ▲ capteur IoT virtuel (script)
```
Workflow d'urgence (orchestrator/WorkflowService) : gRPC (alerte) → SOAP (CNAM) → REST (ambulance) → GraphQL (fiche médecin).

## Prérequis : Java 17, Maven 3.9+ (Docker optionnel)

## Lancement avec Docker
    docker compose up --build
Puis http://localhost:3000

## Lancement sans Docker (7 terminaux, depuis la racine)
    mvn install -DskipTests                       # compile tout + génère le code gRPC
    mvn -pl soap-service spring-boot:run
    mvn -pl rest-service spring-boot:run
    mvn -pl graphql-service spring-boot:run
    mvn -pl grpc-service spring-boot:run
    mvn -pl orchestrator spring-boot:run
    mvn -pl api-gateway spring-boot:run
    mvn -pl web-client spring-boot:run

## Comptes de démonstration
| Identifiant | Mot de passe | Rôle |
|---|---|---|
| patient1 | patient | Patient (P001) |
| dr.ben | doctor | Médecin |
| admin | admin | Administrateur |

## Scénario de démo
1. Fenêtre A : connexion `patient1` (accueil = capteur gRPC en direct).
2. Fenêtre B : connexion `admin` → bouton « Simuler une crise » (ou bouton démo côté patient).
3. Fenêtre A : bannière d'alerte + workflow ; onglet Urgence = ambulance qui roule sur la carte.
4. Fenêtre C : `dr.ben` → onglet Interventions : la fiche GraphQL est apparue.

## Assistant
- Sans clé : mode « règles » (mots-clés fr/en/ar) qui utilise les mêmes outils.
- Avec un vrai LLM : `set ANTHROPIC_API_KEY=...` (ou variable Docker) avant de lancer l'orchestrateur.
- Les outils passent par la Gateway avec le token du patient ; réserver/annuler exige un « oui ».

## Documentation technique
Plateforme démarrée : `sh docs/export-docs.sh` produit cnam.wsdl, openapi.json, schema.graphqls, telemetrie.proto.
Swagger UI : http://localhost:8082/swagger-ui.html — GraphiQL : http://localhost:8083/graphiql
Test gRPC : BloomRPC / grpcurl avec `grpc-contract/src/main/proto/telemetrie.proto` (port 9090).

## Données CNAM : simulation
Les tarifs (consultation généraliste 30 DT, spécialiste 45 DT) s'inspirent des tarifs conventionnels CNAM ; les taux (80 % / 50 %) suivent le cahier des charges.
La CNAM réelle fonctionne avec 3 filières (publique, privée avec médecin de famille, remboursement des frais) : elles ne sont pas simulées ici.

## Limites connues (projet pédagogique)
Données en mémoire (pas de base), mots de passe en clair dans la Gateway, gRPC sans TLS.
