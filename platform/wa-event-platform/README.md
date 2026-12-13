# Plataforma de eventos

Servicio base Java 21 y Spring Boot para la plataforma de eventos. El puerto se configura con `SERVER_PORT` (por defecto 8080). Los endpoints operativos de Actuator deben restringirse según el entorno.

Por defecto solo se exponen `health` e `info`; Prometheus no está disponible por HTTP. Para habilitar métricas en un entorno, configure explícitamente la exposición de Actuator y proteja el acceso mediante aislamiento de red o autenticación.

Para verificar: `./mvnw -q -B verify` (Windows: `mvnw.cmd -q -B verify`).

`RecordRecoveryService.processAndCommit` procesa cada registro sin concurrencia dentro de su partición y confirma el
offset únicamente después del efecto durable o de confirmar DLQ. Ante un fallo de DLQ registra una alerta y vuelve a
posicionar el consumidor en el registro pendiente: el consumidor debe detener el procesamiento de ese lote y volver
a consultar Kafka. Los errores transitorios se intentan cuatro veces con esperas de 1, 5 y 30 segundos; durante las
esperas el hilo del consumidor queda bloqueado. Configure `max.poll.interval.ms` por encima de la duración máxima del
procesamiento y de publicación a DLQ. La caída entre publicación y confirmación puede duplicar entradas de DLQ.

El reproceso posterior no garantiza el orden de efectos. Si se requiere orden estricto, el consumidor debe bloquear
duraderamente la conversación hasta resolver el fallo. No hay reproceso automático: solo soporte autorizado, tras
diagnóstico y corrección, invoca la acción de soporte con un token OIDC del proveedor corporativo. El sujeto y el rol
salen de claims verificados (`REPLAY_SUPPORT_ROLE`, por defecto `support-replay`); no se acepta un nombre de actor
como prueba de identidad. Antes y después del intento se escribe una fila inmutable en PostgreSQL (`replay_audit`):
actor, marca UTC, topic/partición/offset de origen, identificadores disponibles, referencia de diagnóstico y
resultado. La tabla no guarda payload ni secretos; el rol de aplicación solo inserta. El contrato se revalida y el
efecto debe ser la misma deduplicación atómica del consumidor. Por defecto `REPLAY_ENABLED=false`; al habilitarlo
hay que configurar emisor y audiencia OIDC, URL TLS de PostgreSQL y credenciales desde el gestor de secretos
(`REPLAY_OIDC_ISSUER_URI`, `REPLAY_OIDC_AUDIENCE`, `REPLAY_DATASOURCE_*`). Sin esa configuración el reproceso se
rechaza. Registros sin identificadores extraíbles requieren diagnóstico manual. La DLQ contiene el registro original
y debe protegerse como dato sensible.

La acción `POST /api/v1/verification-replays` recibe `Authorization: Bearer <token>` y un JSON como
`{"partition":0,"offset":42,"diagnosisReference":"INC-123"}`. Lee esa posición de `wa.message.dlq.v1` y
aplica el efecto idempotente del consumidor de verificación en la base configurada. Configure
`REPLAY_VERIFICATION_GROUP` con su grupo; se rechazan registros de otros grupos. Esta acción no reprocesa los
efectos de gateway u orquestador: cada consumidor debe aportar su propia integración de reproceso e idempotencia.

Las migraciones usan `REPLAY_MIGRATION_USERNAME` y `REPLAY_MIGRATION_PASSWORD`, distintos de las credenciales
de ejecución. Un administrador debe conceder al rol de ejecución INSERT sobre `replay_audit` y USAGE sobre
`replay_audit_id_seq`, sin UPDATE, DELETE, TRUNCATE, TRIGGER ni pertenencia al rol propietario. También necesita
los permisos correspondientes para `verification_effect`. El servicio comprueba los privilegios efectivos de
la auditoría al iniciar y rechaza una configuración insegura. Las credenciales se suministran por separado.

Para iniciar el broker local KRaft: `docker compose -f compose.kafka.yml up -d`. El puerto se publica únicamente en `127.0.0.1`; el listener para la máquina usa `localhost:9092`. `KAFKA_HOST_ADDRESS` cambia la dirección anunciada y `KAFKA_HOST_PORT` el puerto publicado, sin cambiar la interfaz local. Los contenedores en la misma red usan `kafka:9094`. Es un nodo sin alta disponibilidad y solo para desarrollo local.

El servicio usa `KAFKA_BOOTSTRAP_SERVERS` (por defecto `localhost:9092`). `KAFKA_TOPIC_PARTITIONS` y `KAFKA_TOPIC_REPLICATION_FACTOR` definen las particiones y réplicas al crear topics (por defecto 3 y 1). `KAFKA_OPERATIONAL_RETENTION_MS` y `KAFKA_DLQ_RETENTION_MS` definen las retenciones en milisegundos (7 y 30 días por defecto). Los cambios de particiones requieren una migración coordinada. Validar retención, capacidad y privacidad antes de producción.

El perfil predeterminado es local y usa PLAINTEXT, sin TLS ni SASL; mantenga el broker aislado. Para el piloto compartido active `SPRING_PROFILES_ACTIVE=shared`. El perfil exige `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_SASL_JAAS_CONFIG`, `KAFKA_SSL_TRUSTSTORE_LOCATION` y `KAFKA_SSL_TRUSTSTORE_PASSWORD`, suministrados por el entorno o gestor de secretos. La configuración JAAS debe usar `org.apache.kafka.common.security.scram.ScramLoginModule` con credenciales SCRAM-SHA-512 propias de esta identidad; no registre su contenido. TLS verifica el nombre del broker. Cada componente debe usar una identidad y credenciales separadas.

Configure los listeners compartidos y entre brokers con TLS y SASL, sus certificados y credenciales mediante el despliegue seguro, y aplique `config/kafka-shared.properties` a cada nodo KRaft. El mapa de identidades, grupos, permisos y la verificación de denegación están en [config/acl.md](config/acl.md). La creación de topics requiere una identidad administrativa distinta de las identidades de aplicación.
# Observabilidad

Por defecto solo se publican los endpoints `health` e `info`; Prometheus no está expuesto. Para habilitarlo,
agregar `observability` a `SPRING_PROFILES_ACTIVE`. El servidor de administración escucha por defecto en
`127.0.0.1:8081`; `MANAGEMENT_ADDRESS` y `MANAGEMENT_PORT` permiten ajustarlo. En ambientes compartidos,
el acceso debe quedar limitado a la red de monitoreo mediante controles de infraestructura.

`/actuator/prometheus` ofrece:

- `events_publish_total{result}` — publicaciones confirmadas o fallidas
- `events_consume_total{result}` — consumos exitosos o con error
- `events_retry_total` — reintentos transitorios antes de DLQ
- `events_dlq_total{result}` — envíos a DLQ confirmados o fallidos
- `events_consumer_lag{group,topic,partition}` — lag observado por grupo y partición
- `events_alert_dlq_publish_failed_total` — alertas por fallo al publicar en DLQ
- `events_alert_lag_sustained_total` — alertas por lag sostenido sobre el umbral

Los umbrales de lag se configuran con `EVENTS_LAG_ALERT_THRESHOLD` (mensajes) y
`EVENTS_LAG_ALERT_SUSTAINED_MS` (milisegundos). Los logs estructurados de publicación y consumo incluyen
`correlationId` en MDC durante el registro y lo limpian al terminar; no contienen payload, secretos ni el
detalle de excepciones. No usar identificadores de eventos como etiquetas de métricas.
