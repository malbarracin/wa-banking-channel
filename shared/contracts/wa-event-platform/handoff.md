# Handoff — wa-event-platform

Contrato operativo de la plataforma de eventos del canal WhatsApp. Gateway, orquestador y soporte integran **solo** por este documento y por los artefactos de `shared/contracts/events/`. No hay dependencia de código entre componentes.

Componente: `platform/wa-event-platform/` · Maven `com.bcra` · paquete `com.bcra.events`.

## Qué expone

### Topics

| Topic | Productor | Consumidor(es) | Particiones (local) | Retención por defecto |
|---|---|---|---:|---|
| `wa.message.received.v1` | Gateway | Orquestador | 3 | 7 días |
| `wa.message.ready-to-send.v1` | Orquestador | Gateway | 3 | 7 días |
| `wa.message.status.v1` | Gateway | Orquestador y observabilidad (grupos independientes) | 3 | 7 días |
| `wa.message.dlq.v1` | Infraestructura de recuperación | Soporte técnico | 3 | 30 días |

Catálogo completo (ACL, notas de retención y contratos): [`shared/contracts/events/topics.md`](../events/topics.md).

Clave de partición: `conversationId` (coincide con el campo del sobre). Headers Kafka obligatorios y coherentes con el sobre: `correlationId`, `eventType`, `eventVersion`. Entrega at-least-once; cada consumidor es idempotente por `(grupo, eventId)`.

### Esquemas versionados (JSON Schema draft-07)

| Artefacto | Uso |
|---|---|
| [`event-envelope.v1.schema.json`](../events/event-envelope.v1.schema.json) | Sobre común (`eventId`, `eventType`, `eventVersion`, `occurredAt` UTC, `correlationId`, `conversationId`, `messageId`, `payload`) |
| [`wa.message.received.v1.schema.json`](../events/wa.message.received.v1.schema.json) | Mensaje inbound normalizado |
| [`wa.message.ready-to-send.v1.schema.json`](../events/wa.message.ready-to-send.v1.schema.json) | Respuesta lista para Twilio |
| [`wa.message.status.v1.schema.json`](../events/wa.message.status.v1.schema.json) | Estado de entrega informado por Twilio |
| [`wa.message.dlq.v1.schema.json`](../events/wa.message.dlq.v1.schema.json) | Registro de recuperación (incluye `originalBase64`, máx. ~1 MiB codificado) |

Ejemplos válidos e inválidos: [`shared/contracts/events/examples/`](../events/examples/).

Los payloads de received / ready-to-send / status son **provisionales** (dato sintético de prueba) hasta acuerdo gateway ↔ orquestador. El sobre y la DLQ están cerrados por especificación. Productores y consumidores validan antes de publicar o procesar; un evento inválido no se publica, y en consumo va a DLQ sin reintentos de negocio.

Cambios incompatibles → nueva versión de esquema y topic. Campo opcional compatible solo mantiene versión si los consumidores desplegados ya lo admiten.

### Actuator y métricas

No hay API de negocio HTTP. Actuator es interfaz operativa y se restringe por ambiente.

| Perfil / default | Endpoints | Bind |
|---|---|---|
| Default | `health`, `info` | puerto de la app (`SERVER_PORT`, 8080) |
| Perfil `observability` | además `prometheus` | servidor de management: `MANAGEMENT_ADDRESS` / `MANAGEMENT_PORT` (por defecto `127.0.0.1:8081`) |

Métricas en `/actuator/prometheus` (solo con perfil `observability`):

- `events_publish_total{result}` — publicaciones confirmadas o fallidas
- `events_consume_total{result}` — consumos exitosos o con error
- `events_retry_total` — reintentos transitorios antes de DLQ
- `events_dlq_total{result}` — envíos a DLQ confirmados o fallidos
- `events_consumer_lag{group,topic,partition}` — lag por grupo y partición
- `events_alert_dlq_publish_failed_total` — alerta por fallo al publicar en DLQ
- `events_alert_lag_sustained_total` — alerta por lag sostenido sobre umbral

Umbrales de lag: `EVENTS_LAG_ALERT_THRESHOLD` (mensajes) y `EVENTS_LAG_ALERT_SUSTAINED_MS` (ms). Logs estructurados (ECS) propagan `correlationId` en MDC durante el registro y lo limpian al terminar; no incluyen payload, secretos ni detalle de excepciones del broker.

En ambientes compartidos, limitar el acceso a Actuator/Prometheus a la red de monitoreo (aislamiento o autenticación de infraestructura).

### Reproceso de verificación (opcional)

Con `REPLAY_ENABLED=true` se habilita `POST /api/v1/verification-replays` (Bearer OIDC). Solo reprocesa el consumidor de verificación de la plataforma; **no** reemplaza el reproceso de gateway u orquestador. Ver sección de políticas.

## Cómo se levanta

### Puerto

- Aplicación: `SERVER_PORT` (por defecto `8080`).
- Management (perfil `observability`): `MANAGEMENT_ADDRESS` + `MANAGEMENT_PORT` (por defecto `127.0.0.1:8081`).

### Broker local (desarrollo)

```bash
docker compose -f platform/wa-event-platform/compose.kafka.yml up -d
```

Listener de host: `localhost:9092` (publicado solo en `127.0.0.1`). Contenedores en la misma red: `kafka:9094`. Nodo único KRaft, sin alta disponibilidad. `KAFKA_HOST_ADDRESS` / `KAFKA_HOST_PORT` ajustan anuncio y puerto publicado sin cambiar la interfaz local.

### Variables de entorno (sin valores secretos)

Referencia completa en `platform/wa-event-platform/.env.example`.

| Variable | Rol |
|---|---|
| `SERVER_PORT` | Puerto HTTP de la aplicación |
| `KAFKA_BOOTSTRAP_SERVERS` | Bootstrap del cluster |
| `KAFKA_TOPIC_PARTITIONS` | Particiones al crear topics (default 3) |
| `KAFKA_TOPIC_REPLICATION_FACTOR` | Réplicas al crear topics (default 1) |
| `KAFKA_OPERATIONAL_RETENTION_MS` | Retención topics operativos (default 7 días) |
| `KAFKA_DLQ_RETENTION_MS` | Retención DLQ (default 30 días) |
| `SPRING_PROFILES_ACTIVE` | Perfiles: vacío/local; `shared`; `observability` |
| `KAFKA_SASL_JAAS_CONFIG` | JAAS SCRAM-SHA-512 (perfil `shared`; secreto) |
| `KAFKA_SSL_TRUSTSTORE_LOCATION` | Truststore TLS (perfil `shared`) |
| `KAFKA_SSL_TRUSTSTORE_PASSWORD` | Contraseña del truststore (perfil `shared`; secreto) |
| `MANAGEMENT_ADDRESS` / `MANAGEMENT_PORT` | Bind del servidor de Actuator (perfil `observability`) |
| `EVENTS_LAG_ALERT_THRESHOLD` / `EVENTS_LAG_ALERT_SUSTAINED_MS` | Umbrales de alerta de lag |
| `REPLAY_ENABLED` | Habilita reproceso de verificación (default `false`) |
| `REPLAY_VERIFICATION_GROUP` | Grupo consumidor de verificación aceptado en reproceso |
| `REPLAY_OIDC_ISSUER_URI` / `REPLAY_OIDC_AUDIENCE` | Emisor y audiencia OIDC |
| `REPLAY_SUPPORT_ROLE` | Rol requerido (default `support-replay`) |
| `REPLAY_DATASOURCE_URL` / `REPLAY_DATASOURCE_USERNAME` / `REPLAY_DATASOURCE_PASSWORD` | PostgreSQL de ejecución (secreto) |
| `REPLAY_MIGRATION_USERNAME` / `REPLAY_MIGRATION_PASSWORD` | Credenciales de migración, distintas de ejecución (secreto) |

Productor: `acks=all`, `enable.idempotence=true`. Consumidor: `enable-auto-commit=false`; no autocrear topics. Configurar `max.poll.interval.ms` por encima de la duración máxima de procesamiento + reintentos + publicación a DLQ.

Verificación del componente: `./mvnw -q -B verify` dentro de `platform/wa-event-platform/` (Windows: `mvnw.cmd`).

## Autorización (TLS / SASL / ACL)

| Ambiente | Seguridad |
|---|---|
| Local aislado | PLAINTEXT permitido; broker solo en loopback |
| Piloto / compartido | Perfil `shared`: `SASL_SSL` + `SCRAM-SHA-512`; TLS con verificación de nombre; credenciales y material TLS desde gestor de secretos |

Matriz de identidades, grupos y permisos mínimos: [`shared/contracts/events/topics.md`](../events/topics.md) (sección ACL) y detalle operativo en `platform/wa-event-platform/config/acl.md` + plantilla de broker `platform/wa-event-platform/config/kafka-shared.properties`.

Resumen de privilegios:

| Identidad | Permisos |
|---|---|
| Gateway | Escribir `received` y `status`; leer `ready-to-send` (+ su grupo) |
| Orquestador | Leer `received` y `status` (+ su grupo); escribir `ready-to-send` |
| Observabilidad | Leer `status` (+ su grupo) |
| Recuperación | Escribir `dlq` |
| Soporte | Leer `dlq` (+ su grupo); reproceso solo con autorización y auditoría |
| Administración | Solo lo necesario para topics/ACL; no identidades de aplicación |

Denegar el resto. Productores idempotentes necesitan `IdempotentWrite` a nivel cluster (no `Write` cluster). DLQ es dato sensible: acceso controlado y auditado.

## Eventos y estados relevantes para quien consume

1. **Inbound validado** — gateway publica en `wa.message.received.v1`; orquestador consume en orden por `conversationId`.
2. **Outbound listo** — orquestador publica en `wa.message.ready-to-send.v1`; gateway consume y envía a Twilio.
3. **Estado de entrega** — gateway publica en `wa.message.status.v1`; orquestador y observabilidad consumen con grupos independientes.
4. **Recuperación** — tras agotar reintentos o ante evento no procesable, la infraestructura publica en `wa.message.dlq.v1`; soporte diagnostica y, si corresponde, reprocesa con autorización.
5. **Trazabilidad** — seguir un mensaje de punta a punta con `correlationId` (headers + MDC + logs). Lag y errores: métricas Actuator / Prometheus.

La plataforma no implementa conversación, webhooks ni reglas de negocio del banco.

## Política de reintentos, DLQ y reproceso

### Reintentos (bloqueantes por partición)

- Cuatro intentos en total ante fallos transitorios; esperas de **1 s, 5 s y 30 s** entre intentos.
- El hilo de la partición queda bloqueado durante las esperas (no se adelantan registros de la misma partición).
- Errores permanentes / evento inválido (JSON, esquema, clave o headers inconsistentes) → DLQ **sin** reintentos de negocio.

### DLQ (`wa.message.dlq.v1`)

- Publicación a DLQ **confirmada** antes de avanzar el offset del registro original.
- Si falla la publicación a DLQ: offset pendiente, reintento de recuperación y alerta (`events_alert_dlq_publish_failed_total`).
- `originalBase64` conserva los bytes originales (incluso no-JSON); máximo de longitud del contrato (~1 MiB codificado). Si se supera el límite: no confirmar el offset como publicado; recuperación controlada y alerta.
- Una caída entre publicación y confirmación puede duplicar entradas de DLQ: soporte deduplica por origen y `eventId` cuando exista.
- Tras derivar a DLQ la partición puede continuar; un **reproceso posterior no garantiza el orden de efectos**. Quien necesite orden estricto debe bloquear la conversación hasta resolver.

### Reproceso

- **No automático.** Solo soporte autorizado tras diagnóstico y corrección.
- Acción de verificación de la plataforma (si `REPLAY_ENABLED=true`): `POST /api/v1/verification-replays` con `Authorization: Bearer <token>` y cuerpo `{"partition":0,"offset":42,"diagnosisReference":"INC-123"}`. Lee esa posición de `wa.message.dlq.v1`, revalida el contrato y aplica la misma deduplicación atómica del consumidor de verificación (`REPLAY_VERIFICATION_GROUP`).
- OIDC: issuer + audience + rol (`REPLAY_SUPPORT_ROLE`). Auditoría inmutable en PostgreSQL (`replay_audit`: actor, UTC, origen, identificadores, diagnóstico, resultado; sin payload ni secretos). Roles de migración y ejecución separados; el de ejecución solo INSERT sobre auditoría.
- Gateway y orquestador deben aportar su propia integración de reproceso e idempotencia; esta acción no los reemplaza.
- No reprocesar automáticamente entradas inválidas ni efectos ya aplicados. Registros sin identificadores extraíbles requieren diagnóstico manual.

## Punteros a contratos

| Ruta | Contenido |
|---|---|
| [`shared/contracts/events/topics.md`](../events/topics.md) | Catálogo de topics, ACL y notas de contrato |
| [`shared/contracts/events/*.schema.json`](../events/) | Esquemas versionados (sobre + cuatro topics) |
| [`shared/contracts/events/examples/`](../events/examples/) | Ejemplos válidos e inválidos |
| `platform/wa-event-platform/` | Implementación, `.env.example`, compose KRaft local, ACL operativa |
| `platform/wa-event-platform/README.md` | Arranque, configuración, topics y verificación |
| `platform/wa-event-platform/AGENTS.md` | Guía para quien mantiene el componente |
| `platform/wa-event-platform/config/acl.md` | Identidades, permisos y verificación de denegación |
| `platform/wa-event-platform/config/kafka-shared.properties` | Plantilla TLS/SASL para nodos del piloto compartido |
| [`delivery/api.md`](../../delivery/api.md) | Actuator, reproceso ops y uso del transporte |
| [`delivery/architecture-overview.md`](../../delivery/architecture-overview.md) | Capas y flujo de un evento |
| [`delivery/qa-manual.md`](../../delivery/qa-manual.md) | Cómo verificar sin API de negocio |
| [`delivery/devops-local.md`](../../delivery/devops-local.md) | Docker, Helm y CI |

## Fuera de este handoff

No hay OpenAPI ni colecciones Postman/Bruno de dominio: no existe API REST de negocio. Este archivo es la fuente de integración por contrato para consumidores de la plataforma; el detalle operativo y de arranque está en el README del componente y en `delivery/`.
