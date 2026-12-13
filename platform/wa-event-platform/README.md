# wa-event-platform — Plataforma de eventos del canal

Transporte asíncrono Kafka (KRaft) con contratos versionados para el canal WhatsApp. Desacopla la recepción del gateway, el procesamiento del orquestador y el envío de respuestas, absorbe picos y reintenta sin bloquear a Twilio. No implementa lógica de conversación ni API de negocio HTTP.

## Funcionalidades

- Topics del piloto: `wa.message.received.v1`, `wa.message.ready-to-send.v1`, `wa.message.status.v1`, `wa.message.dlq.v1`
- Validación JSON Schema antes de publicar; productor con `acks=all` e idempotencia Kafka
- Consumidor de verificación de prueba: orden por `conversationId` e idempotencia por `(grupo, eventId)`
- Reintentos bloqueantes por partición (1 s / 5 s / 30 s) y DLQ confirmada antes de avanzar el offset
- Observabilidad: Actuator (`health`/`info`; `prometheus` con perfil `observability`), métricas de lag/errores y `correlationId` en MDC
- Reproceso de verificación opcional: `POST /api/v1/verification-replays` (OIDC + auditoría PostgreSQL; `REPLAY_ENABLED=false` por defecto)
- Seguridad piloto: perfil `shared` con SASL_SSL / SCRAM-SHA-512 y ACL documentadas

## Stack

| | |
|---|---|
| Lenguaje | Java 21 |
| Framework | Spring Boot 3.5.7 |
| Mensajería | Apache Kafka (Spring Kafka), KRaft local |
| Persistencia (reproceso) | PostgreSQL + Flyway (solo con `REPLAY_ENABLED=true`); H2 en tests |
| Build | Maven (wrapper incluido) |
| Métricas | Micrometer + Prometheus registry |

## Requisitos

- JDK 21
- Docker / Docker Compose (broker local o stack completo)
- (Opcional) PostgreSQL y proveedor OIDC si se habilita el reproceso

## Cómo correrlo

### Local (app en el host + Kafka)

```powershell
cd platform/wa-event-platform
copy .env.example .env
docker compose -f compose.kafka.yml up -d
.\mvnw.cmd spring-boot:run
curl http://localhost:8080/actuator/health
```

Broker: `localhost:9092` (publicado en `127.0.0.1`). Contenedores en la misma red usan `kafka:9094`. Nodo único KRaft, solo desarrollo.

### Con Docker (app + Kafka)

```powershell
cd platform/wa-event-platform
copy .env.example .env
docker compose up -d --build
curl http://localhost:8080/actuator/health
```

Imagen desde la raíz del repo (el POM empaqueta `shared/contracts/events`):

```powershell
docker build -f platform/wa-event-platform/Dockerfile .
```

Detalle de compose, Helm y CI: [`delivery/devops-local.md`](../../delivery/devops-local.md).

## Configuración

| Variable / propiedad | Para qué | Valor por defecto |
|---|---|---|
| `SERVER_PORT` | Puerto HTTP de la aplicación | `8080` |
| `KAFKA_BOOTSTRAP_SERVERS` | Bootstrap del cluster | `localhost:9092` |
| `KAFKA_TOPIC_PARTITIONS` | Particiones al crear topics | `3` |
| `KAFKA_TOPIC_REPLICATION_FACTOR` | Réplicas al crear topics | `1` |
| `KAFKA_OPERATIONAL_RETENTION_MS` | Retención topics operativos | 7 días |
| `KAFKA_DLQ_RETENTION_MS` | Retención DLQ | 30 días |
| `SPRING_PROFILES_ACTIVE` | Perfiles (`dev`, `docker`, `shared`, `observability`) | local PLAINTEXT |
| `KAFKA_SASL_JAAS_CONFIG` | JAAS SCRAM-SHA-512 (perfil `shared`) | — (secreto) |
| `KAFKA_SSL_TRUSTSTORE_LOCATION` / `_PASSWORD` | Truststore TLS (perfil `shared`) | — |
| `MANAGEMENT_ADDRESS` / `MANAGEMENT_PORT` | Bind Actuator (perfil `observability`) | `127.0.0.1` / `8081` |
| `EVENTS_LAG_ALERT_THRESHOLD` / `_SUSTAINED_MS` | Alerta de lag sostenido | `1000` / `60000` |
| `REPLAY_ENABLED` | Habilita reproceso de verificación | `false` |
| `REPLAY_VERIFICATION_GROUP` | Grupo consumidor aceptado en reproceso | vacío |
| `REPLAY_OIDC_ISSUER_URI` / `REPLAY_OIDC_AUDIENCE` | Emisor y audiencia OIDC | — |
| `REPLAY_SUPPORT_ROLE` | Rol requerido | `support-replay` |
| `REPLAY_DATASOURCE_*` / `REPLAY_MIGRATION_*` | PostgreSQL ejecución vs migración | — (secretos) |

Referencia sin secretos: [`.env.example`](.env.example). ACL del piloto: [`config/acl.md`](config/acl.md).

## Transporte y operación (no hay API de negocio)

No hay CRUD ni endpoints de dominio. La integración entre equipos es por **topics y esquemas**. La superficie HTTP es operativa:

| Método | Ruta | Qué hace | Condición |
|---|---|---|---|
| GET | `/actuator/health` | Salud del proceso | Siempre |
| GET | `/actuator/info` | Info de la app | Siempre |
| GET | `/actuator/prometheus` | Métricas (lag, errores, DLQ, …) | Perfil `observability` en `:8081` |
| POST | `/api/v1/verification-replays` | Reproceso autorizado de una entrada DLQ del consumidor de verificación | `REPLAY_ENABLED=true` + OIDC |

### Errores (acción de soporte)

Contrato uniforme `ErrorResponse`: `code`, `message`, `details`, `timestamp`.

```json
{
  "code": "VALIDATION_ERROR",
  "message": "La solicitud tiene datos inválidos",
  "details": [{ "field": "diagnosisReference", "message": "must not be blank" }],
  "timestamp": "2026-12-13T12:00:00Z"
}
```

Códigos: `VALIDATION_ERROR`, `BAD_REQUEST`, `NOT_FOUND`, `CONFLICT`, `INTERNAL_ERROR`. Sin stack traces ni mensajes internos en respuestas.

Guía con curl y métricas: [`delivery/api.md`](../../delivery/api.md).

## Topics y contratos

| Topic | Productor | Consumidor |
|---|---|---|
| `wa.message.received.v1` | Gateway | Orquestador |
| `wa.message.ready-to-send.v1` | Orquestador | Gateway |
| `wa.message.status.v1` | Gateway | Orquestador y observabilidad |
| `wa.message.dlq.v1` | Recuperación | Soporte |

Clave: `conversationId`. Headers: `correlationId`, `eventType`, `eventVersion`. Catálogo y ACL: [`shared/contracts/events/topics.md`](../../shared/contracts/events/topics.md). Esquemas y ejemplos: [`shared/contracts/events/`](../../shared/contracts/events/). Handoff de integración: [`shared/contracts/wa-event-platform/handoff.md`](../../shared/contracts/wa-event-platform/handoff.md).

Los payloads de received / ready-to-send / status son **provisionales** hasta acuerdo gateway ↔ orquestador. El sobre y la DLQ están cerrados.

## Cómo validar (sin colección REST de negocio)

No hay colección Postman/Bruno de API de dominio: no aplica. Validar con:

1. `.\mvnw.cmd -q -B verify` — orden, idempotencia, DLQ, esquemas, observabilidad, seguridad
2. Productor/consumidor de prueba del propio componente (tests de verificación e integración Kafka)
3. Actuator: `GET /actuator/health` y, con perfil `observability`, `GET http://127.0.0.1:8081/actuator/prometheus`
4. Paso a paso: [`delivery/qa-manual.md`](../../delivery/qa-manual.md)

## Tests

```powershell
cd platform/wa-event-platform
.\mvnw.cmd -q -B verify
```

Cubre unitarios e integración (Embedded Kafka / Testcontainers según caso), contrato de errores HTTP, exposición de Actuator, retención/topics, productor, recuperación/DLQ, lag, replay y ACL/seguridad de configuración. JaCoCo exige ≥ 80 % de líneas.

## Estructura del proyecto

```
platform/wa-event-platform/
├── src/main/java/com/bcra/events/
│   ├── config/           # Topics, observabilidad, replay
│   ├── contract/service/ # Validación de esquemas
│   ├── messaging/        # Productor, DLQ, controller de soporte, DTOs
│   ├── verification/     # Efecto idempotente de prueba
│   └── exception/        # Contrato de errores HTTP
├── compose.kafka.yml     # Broker KRaft local
├── docker-compose.yml    # App + Kafka
├── config/               # ACL y plantilla SASL_SSL del piloto
└── Dockerfile
```

## Documentación

| Documento | Para qué |
|---|---|
| [`delivery/api.md`](../../delivery/api.md) | Actuator, reproceso y uso del transporte |
| [`delivery/architecture-overview.md`](../../delivery/architecture-overview.md) | Capas, flujo de un evento, decisiones |
| [`delivery/qa-manual.md`](../../delivery/qa-manual.md) | Cómo verificar orden, DLQ, esquemas y métricas |
| [`delivery/devops-local.md`](../../delivery/devops-local.md) | Docker, Helm y CI |
| [`shared/contracts/wa-event-platform/handoff.md`](../../shared/contracts/wa-event-platform/handoff.md) | Contrato para gateway / orquestador / soporte |
| [`AGENTS.md`](AGENTS.md) | Guía para quien toque este código |
| [`specs/plataforma-eventos/`](../../specs/plataforma-eventos/) | Requisitos y arquitectura (fuente) |
| [`docs/adr/`](../../docs/adr/) | ADRs (Kafka, at-least-once, partición) |

## Políticas operativas (resumen)

`RecordRecoveryService` procesa sin concurrencia dentro de la partición y confirma el offset solo tras efecto durable o DLQ confirmada. Fallo de DLQ: offset pendiente y alerta. El reproceso posterior **no** garantiza orden de efectos. Configurar `max.poll.interval.ms` por encima del peor caso de reintentos + DLQ. Detalle en el handoff y en ADRs.
