# Calidad SonarQube — wa-event-platform

Análisis del componente `platform/wa-event-platform` (clave SonarQube: `wa-event-platform`).

Servidor: `http://localhost:9100` · Quality profile: Sonar way core · Fecha: 2026-12-13

## Estado del Quality Gate

| Momento | Estado |
|---------|--------|
| Primer análisis | **PASSED** (con 1 bug abierto que no entraba en las condiciones de código nuevo del gate) |
| Tras corrección y reanálisis | **PASSED** — `new_violations=0`, `new_duplicated_lines_density=0.0` |

Dashboard: `http://localhost:9100/dashboard?id=wa-event-platform`

## Métricas (análisis final)

| Métrica | Valor |
|---------|-------|
| LOC | 1118 |
| Coverage | 82.3 % |
| Bugs | 0 |
| Vulnerabilities | 0 |
| Code smells | 0 |
| Security hotspots | 0 |
| Duplicación | 0.0 % |
| Reliability / Security / Maintainability | A / A / A |

## Issues encontrados por tipo y severidad

### Primer análisis

| Tipo | Severidad | Cantidad | Regla |
|------|-----------|----------|-------|
| Bug | CRITICAL | 1 | `java:S9352` — ambigüedad de autowiring de `ReplayService` |
| Vulnerability | — | 0 | — |
| Code smell | — | 0 | — |
| Security hotspot | — | 0 | — |

### Análisis final

Ningún issue OPEN/CONFIRMED.

## Corregidos

| Issue | Dónde | Qué se hizo |
|-------|-------|-------------|
| `java:S9352` | `ReplayConfiguration.verificationReplayService` | Se añadió `@Qualifier("enabledReplayService")` en el parámetro `ReplayService`. Los beans `enabledReplayService` y `disabledReplayService` ya eran mutuamente excluyentes por `@ConditionalOnProperty` / `@ConditionalOnMissingBean`; el calificador elimina la ambigüedad estática sin cambiar el comportamiento en runtime. |

## Justificados

Ninguno. No se bajaron umbrales, no se desactivaron reglas y no se usó `NOSONAR` / `@SuppressWarnings`.

## Pendientes

Ninguno.

## Verificación

```text
cd platform/wa-event-platform
.\mvnw.cmd -B clean verify org.sonarsource.scanner.maven:sonar-maven-plugin:sonar ^
  -Dsonar.host.url=http://localhost:9100 ^
  -Dsonar.projectKey=wa-event-platform ^
  -Dsonar.qualitygate.wait=true

.\mvnw.cmd -q -B verify
```

Ambos comandos terminaron en verde tras la corrección.
