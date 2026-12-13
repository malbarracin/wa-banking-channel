# Plataforma de eventos

Servicio base Java 21 y Spring Boot para la plataforma de eventos. El puerto se configura con `SERVER_PORT` (por defecto 8080). Los endpoints operativos de Actuator deben restringirse según el entorno.

Por defecto solo se exponen `health` e `info`; Prometheus no está disponible por HTTP. Para habilitar métricas en un entorno, configure explícitamente la exposición de Actuator y proteja el acceso mediante aislamiento de red o autenticación.

Para verificar: `./mvnw -q -B verify` (Windows: `mvnw.cmd -q -B verify`).

Para iniciar el broker local KRaft: `docker compose -f compose.kafka.yml up -d`. El listener para la máquina usa `localhost:9092`; `KAFKA_HOST_ADDRESS` y `KAFKA_HOST_PORT` permiten cambiar la dirección anunciada y el puerto publicado. Los contenedores en la misma red usan `kafka:9094`. Es un nodo sin alta disponibilidad y solo para desarrollo local.

El servicio usa `KAFKA_BOOTSTRAP_SERVERS` (por defecto `localhost:9092`). `KAFKA_TOPIC_PARTITIONS` y `KAFKA_TOPIC_REPLICATION_FACTOR` definen las particiones y réplicas al crear topics (por defecto 3 y 1). `KAFKA_OPERATIONAL_RETENTION_MS` y `KAFKA_DLQ_RETENTION_MS` definen las retenciones en milisegundos (7 y 30 días por defecto). Los cambios de particiones requieren una migración coordinada. Validar retención, capacidad y privacidad antes de producción.

En ambientes compartidos aplicar `config/kafka-shared.properties` a cada broker; la opción de consumidor también está deshabilitada. El broker local usa PLAINTEXT: fuera de local se requieren TLS, SASL y ACL por topic antes del despliegue.
