# Acceso Kafka en ambientes compartidos

El despliegue debe configurar listeners SASL_SSL con SCRAM-SHA-512, certificados confiables y verificación de nombres; proteger también las conexiones entre nodos y al controlador. Crear usuarios SCRAM y almacenar contraseñas y material TLS en el gestor de secretos. Configurar `StandardAuthorizer` en todos los brokers y controladores, sin acceso por defecto; reservar `super.users` para identidades de administración y nodos, nunca para aplicaciones. Los nombres siguientes son identidades y grupos de ejemplo que deben asignarse de forma exclusiva en cada ambiente. No usar comodines ni conceder permisos de administración a aplicaciones.

En cada nodo combinar `kafka-shared.properties` con la topología KRaft y los valores privados entregados por el despliegue. Como mínimo, el listener de clientes y el de replicación deben usar `SASL_SSL`, `sasl.enabled.mechanisms=SCRAM-SHA-512` y `sasl.mechanism.inter.broker.protocol=SCRAM-SHA-512`; configurar para cada listener su JAAS, keystore y truststore, y anunciar nombres que coincidan con los certificados. El listener de controlador también debe usar TLS y autenticación entre nodos; sus principals deben estar autorizados para las operaciones internas. Los usuarios SCRAM de nodos KRaft deben existir antes del arranque inicial del cluster. Ajustar `super.users` a esas identidades internas y a la identidad administrativa mediante el mecanismo seguro del despliegue. Nunca exponer un listener PLAINTEXT en el ambiente compartido.

`kafka-shared.properties` es una plantilla para nodos combinados broker/controlador: Kafka no sustituye sus marcadores por sí solo. El despliegue debe renderizar todos los `${...}` desde configuración y secretos externos a un archivo privado legible solo por el proceso Kafka, sin imprimirlo ni versionarlo, y añadir las propiedades operativas propias del cluster (incluido `log.dirs`). `KAFKA_NODE_ID` y `KAFKA_CONTROLLER_QUORUM_VOTERS` identifican la topología; `KAFKA_CLIENT_ADDRESS` y `KAFKA_INTERNAL_ADDRESS` incluyen nombre DNS y puerto. Los nombres anunciados y los del quorum deben coincidir con los certificados. Los tres valores JAAS son entradas completas de `ScramLoginModule`; los listeners interno y controlador incluyen las credenciales salientes del nodo. Las rutas y contraseñas TLS corresponden al keystore PKCS12 del nodo y al truststore de CA confiables. `KAFKA_SUPER_USERS` contiene exclusivamente principals internos y administrativos separados por punto y coma. Aprovisionar las credenciales SCRAM de los nodos al formatear el almacenamiento KRaft antes del primer arranque, proteger los archivos generados y rotar secretos mediante el gestor del ambiente.

| Identidad | Topic | Permiso | Grupo |
|---|---|---|---|
| `User:gateway` | `wa.message.received.v1`, `wa.message.status.v1` | Write | — |
| `User:gateway` | `wa.message.ready-to-send.v1` | Read | `wa-gateway` |
| `User:orchestrator` | `wa.message.received.v1`, `wa.message.status.v1` | Read | `wa-orchestrator` |
| `User:orchestrator` | `wa.message.ready-to-send.v1` | Write | — |
| `User:observability` | `wa.message.status.v1` | Read | `wa-observability` |
| `User:recovery` | `wa.message.dlq.v1` | Write | — |
| `User:support` | `wa.message.dlq.v1` | Read | `wa-support` |

Read y Write implican Describe del topic en Kafka. Conceder Read solo sobre el grupo indicado a cada consumidor. Para productores idempotentes conceder además `IdempotentWrite` sobre el cluster a cada identidad que produzca; no conceder `Write` sobre el cluster. El aprovisionamiento de topics, configuración y ACL corresponde a una identidad administrativa separada y auditada; no habilitar creación automática. El acceso de soporte a DLQ debe ser controlado y auditado. El reproceso necesita autorización separada y explícita para el topic de destino, limitada al tiempo y alcance aprobados.

Ejemplo de aplicación con `kafka-acls.sh`, usando un archivo de cliente administrativo protegido que contiene TLS/SASL y sin credenciales en la línea de comandos (repetir por cada fila y topic, sustituyendo identidad y grupo):

```sh
kafka-acls.sh --bootstrap-server "$KAFKA_BOOTSTRAP_SERVERS" --command-config "$KAFKA_ADMIN_CONFIG" --add --allow-principal User:gateway --operation Write --topic wa.message.received.v1
kafka-acls.sh --bootstrap-server "$KAFKA_BOOTSTRAP_SERVERS" --command-config "$KAFKA_ADMIN_CONFIG" --add --allow-principal User:gateway --operation Read --topic wa.message.ready-to-send.v1 --group wa-gateway
kafka-acls.sh --bootstrap-server "$KAFKA_BOOTSTRAP_SERVERS" --command-config "$KAFKA_ADMIN_CONFIG" --add --allow-principal User:gateway --operation IdempotentWrite --cluster
```

La aplicación de plataforma que crea los topics necesita una identidad de aprovisionamiento separada con permisos administrativos acotados a esos cuatro topics. No compartirla con consumidores ni productores.

## Verificación pendiente en un cluster con ACL

Con `KAFKA_GATEWAY_CONFIG` apuntando a un archivo protegido del cliente autenticado como gateway, ejecutar este comando contra un cluster compartido de prueba ya aprovisionado. Debe fallar con `TOPIC_AUTHORIZATION_FAILED`: gateway no puede leer `received`. El grupo usado es el autorizado para gateway, de modo que la denegación comprueba el permiso del topic.

```sh
kafka-console-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP_SERVERS" --consumer.config "$KAFKA_GATEWAY_CONFIG" --topic wa.message.received.v1 --group wa-gateway --from-beginning --timeout-ms 10000
```

Comprobar también que gateway puede leer `ready-to-send` y escribir `received`, y repetir pruebas positivas y negativas por identidad antes de habilitar el piloto. No hay cluster con ACL incluido en el entorno local.
