#!/bin/sh
# Exporte la documentation technique (plateforme démarrée) :
#   WSDL (SOAP), OpenAPI (REST), SDL (GraphQL), .proto (gRPC)
cd "$(dirname "$0")"
curl -s "http://localhost:8081/soap/cnam?wsdl"  -o cnam.wsdl
curl -s "http://localhost:8082/v3/api-docs"      -o openapi.json
cp ../graphql-service/src/main/resources/graphql/schema.graphqls .
cp ../grpc-contract/src/main/proto/telemetrie.proto .
echo "Documentation exportée dans docs/"
