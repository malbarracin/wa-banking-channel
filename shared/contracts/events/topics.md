# Catálogo de topics del canal

| Topic | Productor | Grupos consumidores (función) | Particiones | Replicación local | Retención |
|---|---|---|---:|---:|---:|
| `wa.message.received.v1` | Gateway | Orquestador | 3 | 1 | 7 días |
| `wa.message.ready-to-send.v1` | Orquestador | Gateway | 3 | 1 | 7 días |
| `wa.message.status.v1` | Gateway | Orquestador y observabilidad, grupos independientes | 3 | 1 | 7 días |
| `wa.message.dlq.v1` | Infraestructura de recuperación | Soporte técnico | 3 | 1 | 30 días |

Los nombres concretos de grupos e identidades se configuran por ambiente. La replicación indicada corresponde solo al nodo local; en el piloto compartido infraestructura valida disponibilidad y replicación. La retención por tiempo es configurable y debe revisarse antes de producción. Mantener estable el número de particiones durante cada versión; un cambio requiere migración coordinada.

## ACL del piloto compartido

| Identidad | Permisos mínimos |
|---|---|
| Gateway | Escribir received y status; leer ready-to-send y usar su grupo consumidor |
| Orquestador | Leer received y status y usar su grupo consumidor; escribir ready-to-send |
| Observabilidad | Leer status y usar su grupo consumidor |
| Infraestructura de recuperación | Escribir DLQ para recuperación |
| Soporte autorizado | Leer DLQ y usar su grupo; reprocesar solo con autorización y auditoría |
| Administración de infraestructura | Administrar exclusivamente los recursos y operaciones necesarios |

Denegar las demás operaciones; limitar permisos de grupos a los propios y conceder los permisos Kafka auxiliares estrictamente necesarios. Usar TLS y SASL, credenciales por componente desde un gestor de secretos y acceso a DLQ controlado y auditado. Local aislado puede operar sin TLS/SASL.

## Contratos

Los esquemas usan JSON Schema draft-07. El sobre exige identificadores, versión, fecha UTC y payload; la clave Kafka coincide con `conversationId` y los headers `correlationId`, `eventType` y `eventVersion` coinciden con el sobre. Productores y consumidores validan antes de publicar o procesar.

Los payloads de received, ready-to-send y status son **provisionales**: `testValue` es únicamente un dato sintético para probar la plataforma. Sus campos definitivos requieren acuerdo entre gateway y orquestador antes de integrar en producción. Los valores de `eventType` en estos ejemplos son provisionales y sujetos al mismo acuerdo.

DLQ es un registro de recuperación independiente del sobre operativo: `originalBase64` conserva los bytes originales, incluso si no son JSON válido, con un máximo de 1 MiB de bytes codificados; `errorCode` es un código sanitizado, sin mensajes de excepción ni stack traces. Los metadatos no incluyen payloads adicionales ni secretos; el original puede contener datos sensibles y requiere control de acceso y retención. Si el registro original supera el límite se requiere recuperación controlada y alerta, sin confirmar el offset como si se hubiera publicado. `attempts` cuenta intentos de procesamiento, pudiendo ser cero para un registro rechazado antes de procesarse.

Los ejemplos válidos e inválidos están en `examples/`. Validar formato UUID y fecha además de las restricciones del esquema; validar bytes base64 al decodificar. Los cambios incompatibles requieren nueva versión de esquema y topic; un campo opcional compatible solo conserva versión cuando los consumidores desplegados ya lo admiten.
