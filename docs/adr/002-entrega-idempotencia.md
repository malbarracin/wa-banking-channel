# ADR 002: Entrega al menos una vez e idempotencia

Estado: aceptado para el canal.

## Contexto y decisión

Reintentos y fallos pueden causar reentregas. Se adopta entrega al menos una vez; cada consumidor deduplica por grupo y `eventId`, con registro y efecto local en una transacción. Los efectos externos necesitan su propia garantía idempotente. El offset solo se confirma después del efecto o de la publicación confirmada en DLQ.

## Consecuencias

Se toleran duplicados sin repetir efectos locales, pero se necesita almacenamiento durable y retención suficiente de claves. No se promete ejecución exactamente una vez para sistemas externos. DLQ y reproceso pueden contener duplicados y requieren diagnóstico y auditoría.
