# Plataforma de eventos

Servicio base Java 21 y Spring Boot para la plataforma de eventos. El puerto se configura con `SERVER_PORT` (por defecto 8080). Los endpoints operativos de Actuator deben restringirse según el entorno.

Por defecto solo se exponen `health` e `info`; Prometheus no está disponible por HTTP. Para habilitar métricas en un entorno, configure explícitamente la exposición de Actuator y proteja el acceso mediante aislamiento de red o autenticación.

Para verificar: `./mvnw -q -B verify` (Windows: `mvnw.cmd -q -B verify`).
