# Plataforma de eventos

Servicio base Java 21 y Spring Boot para la plataforma de eventos. El puerto se configura con `SERVER_PORT` (por defecto 8080). Los endpoints operativos de Actuator deben restringirse según el entorno.

Por defecto solo se exponen `health` e `info`; Prometheus no está disponible por HTTP. Para habilitar métricas en un entorno, configure explícitamente la exposición de Actuator y proteja el acceso mediante aislamiento de red o autenticación.

Para verificar: `./mvnw -q -B verify` (Windows: `mvnw.cmd -q -B verify`).

Para iniciar el broker local KRaft: `docker compose -f compose.kafka.yml up -d`. El puerto se publica únicamente en `127.0.0.1`; el listener para la máquina usa `localhost:9092`. `KAFKA_HOST_ADDRESS` cambia la dirección anunciada y `KAFKA_HOST_PORT` el puerto publicado, sin cambiar la interfaz local. Los contenedores en la misma red usan `kafka:9094`. Es un nodo sin alta disponibilidad y solo para desarrollo local.

El servicio usa `KAFKA_BOOTSTRAP_SERVERS` (por defecto `localhost:9092`). `KAFKA_TOPIC_PARTITIONS` y `KAFKA_TOPIC_REPLICATION_FACTOR` definen las particiones y réplicas al crear topics (por defecto 3 y 1). `KAFKA_OPERATIONAL_RETENTION_MS` y `KAFKA_DLQ_RETENTION_MS` definen las retenciones en milisegundos (7 y 30 días por defecto). Los cambios de particiones requieren una migración coordinada. Validar retención, capacidad y privacidad antes de producción.

El perfil predeterminado es local y usa PLAINTEXT, sin TLS ni SASL; mantenga el broker aislado. Para el piloto compartido active `SPRING_PROFILES_ACTIVE=shared`. El perfil exige `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_SASL_JAAS_CONFIG`, `KAFKA_SSL_TRUSTSTORE_LOCATION` y `KAFKA_SSL_TRUSTSTORE_PASSWORD`, suministrados por el entorno o gestor de secretos. La configuración JAAS debe usar `org.apache.kafka.common.security.scram.ScramLoginModule` con credenciales SCRAM-SHA-512 propias de esta identidad; no registre su contenido. TLS verifica el nombre del broker. Cada componente debe usar una identidad y credenciales separadas.

Configure los listeners compartidos y entre brokers con TLS y SASL, sus certificados y credenciales mediante el despliegue seguro, y aplique `config/kafka-shared.properties` a cada nodo KRaft. El mapa de identidades, grupos, permisos y la verificación de denegación están en [config/acl.md](config/acl.md). La creación de topics requiere una identidad administrativa distinta de las identidades de aplicación.
# Observabilidad

Por defecto solo se publican los endpoints `health` e `info`; Prometheus no está expuesto. Para habilitarlo,
agregar `observability` a `SPRING_PROFILES_ACTIVE`. El servidor de administración escucha por defecto en
`127.0.0.1:8081`; `MANAGEMENT_ADDRESS` y `MANAGEMENT_PORT` permiten ajustarlo. En ambientes compartidos,
el acceso debe quedar limitado a la red de monitoreo mediante controles de infraestructura.

`/actuator/prometheus` ofrece `events_publish_total` con la etiqueta `result` (`success` o `error`),
contabilizada al confirmarse o fallar el envío. Los logs estructurados de publicación incluyen `correlationId`
y no contienen el cuerpo del evento ni el detalle de errores. No usar identificadores de eventos como etiquetas
de métricas.
