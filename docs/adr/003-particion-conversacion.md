# ADR 003: Partición por conversación

Estado: aceptado para el canal.

## Contexto y decisión

Los eventos de una conversación usan `conversationId` como clave Kafka. Cada partición se procesa secuencialmente; los reintentos bloquean esa partición durante la política definida en la especificación.

## Consecuencias

Se conserva el orden de publicación dentro de una partición, con costo de bloqueo para otras conversaciones de la misma partición. Tras enviar a DLQ, un reproceso posterior no garantiza orden de efectos; quien lo necesite bloquea duraderamente la conversación. Cambiar el número de particiones requiere migración coordinada porque puede cambiar la asignación de claves.
