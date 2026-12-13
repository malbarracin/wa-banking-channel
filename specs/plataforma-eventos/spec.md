# Plataforma de eventos — especificación

## Propósito

Proveer al gateway y al orquestador transporte asíncrono con contratos versionados, para desacoplar recepción, procesamiento y salida, absorber picos y permitir reintentos sin bloquear a Twilio.

## Alcance y datos del proyecto

- Componente y artefacto: `wa-event-platform`, en `platform/wa-event-platform/`; Dockerfile en esa carpeta. No depende de otro componente del programa.
- Grupo Maven: `com.bcra`; paquete base: `com.bcra.events`. Contratos de eventos y catálogo: `shared/contracts/events/`. Handoff del componente: `shared/contracts/wa-event-platform/`.
- Gateway: `gateway/wa-twilio-gateway/`; orquestador: `platform/wa-channel-orchestrator/`. Se integran mediante contratos, sin compartir código.
- Convención de topics: prefijo `wa.` y forma `wa.<entidad>.<hecho>.v<n>`. Los cuatro nombres siguientes están fijados por la ficha.
- Fuera de alcance: lógica de negocio o conversación, usar Kafka como base de datos y exponer topics directamente a Twilio.

| Topic | Productor | Consumidor | Propósito |
|---|---|---|---|
| `wa.message.received.v1` | Gateway | Orquestador | Mensaje inbound validado y normalizado |
| `wa.message.ready-to-send.v1` | Orquestador | Gateway | Respuesta lista para Twilio |
| `wa.message.status.v1` | Gateway | Orquestador y observabilidad | Estado de entrega informado por Twilio |
| `wa.message.dlq.v1` | Infraestructura | Soporte técnico | Eventos fallidos para diagnóstico o reproceso |

## Decisiones de arquitectura y ADRs

La ficha fija Kafka como backbone asíncrono, entrega al menos una vez con consumidores idempotentes, partición por `conversationId` y contratos versionados sin secretos ni datos personales innecesarios. Deben documentarse ADRs para Kafka, entrega al menos una vez e idempotencia, y partición por conversación. Las políticas concretas siguientes fueron definidas por arquitectura para el piloto el 2026-12-13.

## Requisitos

### Requisito: Transporte y configuración
La plataforma DEBE ofrecer Kafka en modo KRaft para desarrollo local y configuración para el piloto y los ambientes posteriores, con los topics y contratos indicados.

#### Escenario: Uso local
- **DADO** el entorno local configurado
- **CUANDO** se inicia la plataforma
- **ENTONCES** hay un nodo, tres particiones por topic y factor de replicación uno
- **Y** el listener de host usa inicialmente `localhost:9092`, configurable, y existe un listener interno separado accesible a los contenedores.

### Requisito: Orden por conversación
La plataforma DEBE usar `conversationId` como clave de partición y preservar el orden de entrega dentro de una conversación.

#### Escenario: Publicación ordenada
- **DADO** un productor y un consumidor de prueba propios
- **CUANDO** se publican eventos sucesivos de la misma conversación
- **ENTONCES** el consumidor los recibe en el orden de publicación.

### Requisito: Idempotencia
Los consumidores DEBEN deduplicar por `eventId` y grupo consumidor; el registro y el efecto local DEBEN ser atómicos. Los efectos externos requieren una clave idempotente propia o mecanismo equivalente. La deduplicación DEBE cubrir al menos la ventana efectiva de reproceso.

#### Escenario: Reentrega
- **DADO** un evento cuyo efecto ya aplicó un consumidor de prueba
- **CUANDO** se reentrega el mismo `eventId` al mismo grupo
- **ENTONCES** no se duplica el efecto.

### Requisito: Contratos y validación
Los eventos DEBEN tener JSON Schema versionado en el catálogo distribuido con validadores y comprobado en CI. Su sobre DEBE contener `eventId` UUID estable entre reentregas, `eventType`, `eventVersion`, `occurredAt` en UTC, `correlationId`, `conversationId`, `messageId` y `payload`. Los headers DEBEN incluir `correlationId`, `eventType` y `eventVersion` coherentes con el sobre; la clave Kafka DEBE coincidir con `conversationId`. Cada tipo DEBE tener un esquema estricto de payload acordado con productores y consumidores. Productores y consumidores DEBEN validar; los eventos NO DEBEN contener secretos ni datos personales innecesarios.

#### Escenario: Publicación inválida
- **DADO** un evento que incumple su esquema versionado
- **CUANDO** el productor intenta publicarlo
- **ENTONCES** la publicación es rechazada.

#### Escenario: Evolución de esquema
- **DADO** un esquema estricto publicado
- **CUANDO** se agrega un campo opcional compatible
- **ENTONCES** se actualizan primero los consumidores y se conserva la versión solo si productores y consumidores desplegados lo admiten.
- **Y** un cambio incompatible usa esquema y topic `v2`, que conviven con `v1` hasta completar la migración.

### Requisito: Reintentos y orden ante fallos
Ante un fallo transitorio el consumidor DEBE realizar cuatro intentos en total, con esperas de 1, 5 y 30 segundos, deteniendo la partición durante ese período. Los errores permanentes, incluido JSON o esquema inválido recibido, DEBEN ir directamente a DLQ; los transitorios, después de agotar los intentos.

#### Escenario: Agotamiento
- **DADO** un evento con fallo transitorio persistente
- **CUANDO** se agotan el intento inicial y los tres reintentos
- **ENTONCES** se publica en `wa.message.dlq.v1`.
- **Y** los eventos posteriores de la partición esperan hasta ese punto.

#### Escenario: Error permanente
- **DADO** un consumidor que recibe JSON inválido o un evento que incumple el esquema
- **CUANDO** detecta el error permanente
- **ENTONCES** lo envía directamente a DLQ sin reintentos de procesamiento.

### Requisito: Confirmación y recuperación de DLQ
El consumidor DEBE confirmar el offset original solo después de confirmar la publicación en DLQ; si falla esa publicación, DEBE mantenerlo pendiente y alertar. Tras enviar a DLQ pueden continuar eventos posteriores. El orden de efectos no está garantizado si luego se reprocesa el fallido; un consumidor que necesite orden estricto de efectos DEBE bloquear duraderamente la conversación hasta resolverlo.

#### Escenario: DLQ indisponible
- **DADO** un evento que debe enviarse a DLQ
- **CUANDO** falla la publicación en DLQ
- **ENTONCES** el offset original permanece pendiente y se genera una alerta.

### Requisito: Reproceso autorizado
El reproceso DEBE requerir diagnóstico, corrección de la causa y acción autorizada de soporte; conservar `eventId`, `conversationId` y `correlationId`, registrar el intento y aplicar la misma validación e idempotencia. NO DEBE reprocesarse automáticamente un evento inválido ni uno cuyo efecto ya fue aplicado.

#### Escenario: Reproceso
- **DADO** un evento en DLQ cuya causa fue diagnosticada y corregida
- **CUANDO** soporte autorizado inicia el reproceso
- **ENTONCES** se conservan los identificadores, se registra el intento y se validan el contrato y la idempotencia.

### Requisito: Retención
La plataforma DEBE configurar limpieza por tiempo, inicialmente siete días para los tres topics operativos y treinta para DLQ. Los valores DEBEN ser configurables y validarse antes de producción frente a privacidad, capacidad y recuperación.

#### Escenario: Política inicial
- **DADO** el piloto con configuración inicial
- **CUANDO** se consulta la retención de los topics
- **ENTONCES** los operativos tienen siete días y DLQ treinta días.

### Requisito: Observabilidad
La plataforma DEBE exponer lag, throughput y errores, y permitir seguir la traza por `correlationId` a través de los componentes. Las acciones relevantes para soporte DEBEN ser auditables sin exponer secretos ni datos personales innecesarios.

#### Escenario: Diagnóstico de evento
- **DADO** un evento publicado con `correlationId`
- **CUANDO** soporte consulta la observabilidad
- **ENTONCES** puede observar lag, errores, throughput y la traza del evento.

### Requisito: Seguridad de acceso
En el piloto compartido y ambientes posteriores la plataforma DEBE usar TLS y SASL, credenciales por componente desde un gestor de secretos y ACL de mínimo privilegio, incluidos grupos de consumidores y operaciones administrativas.

#### Escenario: Accesos autorizados
- **DADO** un componente autenticado
- **CUANDO** solicita acceso a un topic
- **ENTONCES** gateway escribe `received` y `status` y lee `ready-to-send`; orquestador lee `received` y `status` y escribe `ready-to-send`; observabilidad lee `status`; infraestructura escribe DLQ y soporte accede a DLQ.
- **Y** se deniegan las operaciones no autorizadas.

## Criterios de aceptación

1. Un productor y consumidor de prueba propios demuestran el orden de publicación para una misma conversación.
2. Una reentrega no duplica efectos en el consumidor de prueba idempotente.
3. Un evento no procesable termina en `wa.message.dlq.v1` después de agotar la política de reintentos aplicable.
4. Se rechaza la publicación de un evento que no cumple su esquema versionado.
5. Se observan lag, errores y la traza por `correlationId` de un evento publicado.
6. Se verifican además fallo permanente, fallo de publicación a DLQ y reproceso autorizado.

## Requisitos no funcionales y supuestos

- La configuración local inicial del puerto de gestión del servicio es `8080`, configurable por ambiente. Un único broker local no proporciona alta disponibilidad.
- La fuente exige absorber picos y observar throughput, pero no fija objetivos numéricos de capacidad o latencia; tampoco fija un timeout de Twilio para esta plataforma. El gateway es responsable de su interacción con Twilio.
- Las decisiones de retención, seguridad y configuración anteriores corresponden al piloto; su aplicación en producción requiere las validaciones indicadas.

## Preguntas abiertas

- Productores y consumidores deben acordar los campos y restricciones de cada payload antes de publicar sus esquemas; la fuente no los especifica.
- El responsable de infraestructura debe validar la topología y replicación del piloto compartido según la infraestructura disponible.
- Los responsables deben validar las retenciones iniciales frente a privacidad, capacidad y recuperación antes de producción.
