# ADR 001: Kafka como transporte asíncrono

Estado: aceptado para el canal.

## Contexto y decisión

Gateway y orquestador necesitan desacoplar recepción, procesamiento y envío, absorber picos y evitar que los reintentos bloqueen al proveedor. Se usa Kafka en modo KRaft con contratos versionados y topics definidos en la especificación. Localmente un nodo facilita desarrollo; la topología compartida se valida con infraestructura.

## Consecuencias

Los componentes se despliegan y recuperan de forma independiente, a costa de operar brokers, seguridad, retención y monitoreo. Kafka no es la base de datos de negocio y Twilio no accede a los topics.
