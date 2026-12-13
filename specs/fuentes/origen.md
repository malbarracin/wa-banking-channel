# Origen de los requisitos

| Campo | Valor |
|---|---|
| Proyecto | mi-proyecto (nombre de configuración; la fuente identifica el programa como Canal WhatsApp Banco) |
| Fuente | Notion y decisiones de arquitectura del piloto |
| Link | [Ficha H0.1](https://app.notion.com/p/3a675bb08ca781db9516c18960a48060); [raíz del roadmap](https://app.notion.com/p/36875bb08ca781ccb11ffff55847b197) |
| Actualizado | 2026-12-13 |

## Requisito → fuente

| Requisito | Área | Id en la fuente |
|---|---|---|
| Transporte y configuración; datos y límites | Plataforma de eventos | H0.1 §§ 1, 4, 5, 7; raíz «Convenciones técnicas» y «Límites»; decisión de arquitectura del piloto 2026-12-13 |
| Orden por conversación; idempotencia | Plataforma de eventos | H0.1 §§ 2, 6, 8; raíz «Reglas transversales»; decisión de arquitectura del piloto 2026-12-13 |
| Contratos y validación | Plataforma de eventos | H0.1 §§ 2–4, 6–7; raíz «Convenciones técnicas»; decisión de arquitectura del piloto 2026-12-13 |
| Reintentos y orden ante fallos; confirmación y recuperación de DLQ; reproceso autorizado | Plataforma de eventos | H0.1 §§ 3–4, 6; decisión de arquitectura del piloto 2026-12-13 |
| Retención | Plataforma de eventos | H0.1 § 4; decisión de arquitectura del piloto 2026-12-13 |
| Observabilidad | Plataforma de eventos | H0.1 §§ 4, 6; raíz «Reglas transversales» |
| Seguridad de acceso | Plataforma de eventos | H0.1 § 4; decisión de arquitectura del piloto 2026-12-13 |
