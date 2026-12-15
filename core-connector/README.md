# core-connector

API System SOAP 1.1 del arquetipo de pagos de Banco Internacional. Reenvía transferencias y consultas al core simulado. La admisión y la certeza técnica del despacho se resuelven en el conector. El flujo de pagos decide el estado de la orden, su idempotencia y su conciliación a partir de la evidencia del core.

## Arquitectura

```mermaid
flowchart LR
    A[core-adapter] -->|SOAP 1.1 sobre HTTP| B[core-connector]
    B -->|SOAP 1.1 sobre HTTP| C[core-mock]
```

El adaptador Spring MVC establece la correlación y valida ruta, método, tipo de contenido, sintaxis XML e identidad SOAP en ese orden. El caso de uso común evalúa la ventana monetaria antes de adquirir el cupo B2B. Una admisión autoriza una invocación del puerto saliente con los bytes originales. El adaptador Apache HttpClient 5 toma una conexión del pool de la operación y devuelve el estado, cuerpo y tipo de contenido de la respuesta de origen.

Las políticas de ventana y cupo viven en `domain/` y reciben un reloj. `application/` contiene el caso de uso y el puerto saliente. `infrastructure/` implementa los adaptadores HTTP y el procesamiento XML. `configuration/` enlaza la configuración y gestiona el ciclo de vida de los clientes HTTP.

## Contratos SOAP

Usa SOAP 1.1 document/literal y `Content-Type: text/xml; charset=UTF-8`. También se admite `text/xml` con UTF-8 implícito. Se acepta `SOAPAction` con comillas dobles o sin ellas y se conserva su valor original. El `Body` debe tener una sola operación, identificada por el nombre local y el namespace del WSDL. [SOAP 1.1, W3C](https://www.w3.org/TR/2000/NOTE-SOAP-20000508/)

| WSDL fuente | Método y ruta en ambos tramos | `SOAPAction` |
|---|---|---|
| [WS_Transferencia.wsdl](contracts/core/WS_Transferencia.wsdl) | `POST /soap/WS_Transferencia` | `urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia` |
| [WS_ConsultaTransferencia.wsdl](contracts/core/WS_ConsultaTransferencia.wsdl) | `POST /soap/WS_ConsultaTransferencia` | `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia` |

Los WSDL suministrados apuntan a `core-mock` en el puerto `1080`. Para consumirlos desde `core-adapter`, configura en el cliente el endpoint del conector en `http://127.0.0.1:8081` con la ruta de la operación.

- `WS_Transferencia` recibe `cuentaOrigen`, `cuentaDestino`, `codigoBancoDestino` opcional, `importe` positivo de hasta dos decimales y `moneda=USD`. El core valida los campos de negocio. `00` con `referenciaCore` confirma el débito en el simulador. `99` sin referencia deja evidencia insuficiente sobre la ejecución.
- `WS_ConsultaTransferencia` recibe `cuentaOrigen` y `fecha` en formato `AAAA-MM-DD`. Devuelve todas las coincidencias informadas por el core, con referencia, cuentas, banco cuando aplica, importe, moneda y fecha de ejecución. `transferencias` vacío es una respuesta exitosa sin coincidencias.
- Cada solicitud se evalúa de manera independiente. Se conserva `X-Correlation-Id` cuando llega una sola cabecera con un valor de 1 a 128 caracteres en el conjunto `[A-Za-z0-9._:-]`. Una cabecera ausente, repetida o inválida se sustituye por un UUID. El identificador se devuelve al consumidor y acompaña cualquier envío al core.

### Rechazos de entrada

| Validación en orden | Respuesta |
|---|---|
| Ruta desconocida | `404` con cuerpo vacío. |
| Método distinto de `POST` en ruta habilitada | `405` con `Allow: POST` y cuerpo vacío. |
| Tipo de contenido ausente o incompatible | `415` con cuerpo vacío. |
| XML mal formado o con DTD | `400` con cuerpo vacío. |
| `SOAPAction`, envolvente o QName de operación incompatible | `500` con Fault `INVALID_SOAP_OPERATION`. |

Cada rechazo conserva la correlación y deja el cupo disponible. El lector XML impide DTD, entidades externas y acceso a esquemas externos.

### Faults propios del conector

Se emiten con HTTP `500` y `Content-Type: text/xml; charset=UTF-8`. `Envelope/Body/Fault` usa el namespace `http://schemas.xmlsoap.org/soap/envelope/`. `faultcode` contiene un QName SOAP 1.1 y `faultstring` un mensaje técnico. Dentro de `detail`, `connectorFault` y sus hijos usan `urn:bancointernacional:arquetipo:core-connector:fault:v1`. El orden de los hijos es `code`, `dispatchStatus` y `retryAt` cuando corresponde.

| `code` | `faultcode` | `dispatchStatus` | `retryAt` y ejemplo |
|---|---|---|---|
| `CORE_NIGHT_WINDOW` | `Server` | `NOT_SENT` | Próxima apertura a las 01:30 locales. [Fault fuente](contracts/connector/CORE_NIGHT_WINDOW.soap.xml) |
| `CORE_TPS_QUOTA_EXCEEDED` | `Server` | `NOT_SENT` | Vencimiento de la admisión más antigua. [Fault fuente](contracts/connector/CORE_TPS_QUOTA_EXCEEDED.soap.xml) |
| `CORE_RESPONSE_TIMEOUT` | `Server` | `UNKNOWN` | Omitido. [Ejemplo](examples/WS_Transferencia/timeout_del_core_res.xml) |
| `CORE_TRANSPORT_ERROR` | `Server` | `UNKNOWN` | Omitido. [Ejemplo](examples/WS_Transferencia/error_de_transporte_res.xml) |
| `INVALID_SOAP_OPERATION` | `Client` | `NOT_SENT` | Omitido. [Ejemplo](examples/WS_ConsultaTransferencia/selector_incompatible_res.xml) |

`retryAt` es un instante con desplazamiento local que indica cuándo volver a solicitar admisión. La decisión sigue sujeta al cupo y a la ventana del momento. Un timeout de consulta es un fallo técnico de la consulta. Un timeout de transferencia deja incierta la ejecución y se resuelve con evidencia del core. Los códigos de `connectorFault` se consumen en `detail` del Fault. `codigoRespuesta` pertenece a la respuesta de negocio.

Los estados HTTP y el XML recibidos del core se reenvían tal cual, incluido HTTP `200` con `99` y HTTP `500` con Fault de origen.

## Casos de uso

[Ejemplos SOAP por operación](examples/README.md)

| Caso | Entrada y condición | Resultado esperado |
|---|---|---|
| T01 · Ejecución confirmada | [Transferencia](examples/WS_Transferencia/transferencia_req.xml), cuenta `00001234`, importe `125.50`, horario habilitado y `SUCCESS`. | Un envío monetario. HTTP `200`, [`00` y referencia](examples/WS_Transferencia/transferencia_00_res.xml). |
| T02 · Error general | Transferencia de T01 con `GENERAL_ERROR`. | Un envío monetario. HTTP `200`, [`99` sin referencia](examples/WS_Transferencia/transferencia_99_res.xml). |
| T03 · Ventana nocturna | Transferencia a las 23:30 del 12 de diciembre de 2026 en Guayaquil. | Cero envíos. `CORE_NIGHT_WINDOW`, `NOT_SENT`, `retryAt=2026-12-13T01:30:00-05:00`. |
| T04 · Cupo compartido | Una consulta consumió el cupo de `1` a las 10:15 del 13 de diciembre de 2026 en Guayaquil. | Cero envíos de la transferencia. `CORE_TPS_QUOTA_EXCEEDED`, `NOT_SENT`, `retryAt=2026-12-13T10:15:01-05:00`. |
| T05 · Timeout ambiguo | Transferencia con `AMBIGUOUS_TIMEOUT`, demora del core de 15 s y espera del conector de 8 s. | Un envío monetario. `CORE_RESPONSE_TIMEOUT` y `UNKNOWN`. Una consulta posterior recupera el débito del simulador. |
| T06 · Fallo de transporte | Transferencia admitida y dependencia sin respuesta HTTP utilizable. | Una invocación del transporte. `CORE_TRANSPORT_ERROR` y `UNKNOWN`. |
| C01 · Consulta nocturna con evidencia | [Consulta](examples/WS_ConsultaTransferencia/consulta_req.xml) por cuenta `00001234` y fecha `2026-12-13` con un débito previo. | Un envío de consulta durante la ventana. HTTP `200` y [evidencia con la misma referencia](examples/WS_ConsultaTransferencia/consulta_con_registro_res.xml). |
| C02 · Consulta vacía | Consulta de C01 con un simulador recién iniciado. | HTTP `200` y [`transferencias` vacío](examples/WS_ConsultaTransferencia/consulta_vacia_res.xml). |
| C03 · Consulta sin cupo | Dos consultas en el mismo instante con cupo `1`. | Primera HTTP `200`. Segunda HTTP `500` con Fault de cuota y cero envíos de la segunda solicitud. |
| C04 · Fault de origen | Consulta con `--query-error=true` en el simulador. | Un envío de consulta. HTTP `500` y [Fault SOAP de origen](examples/WS_ConsultaTransferencia/fault_del_core_res.xml), conservado byte a byte. |
| E01 · Selector incompatible | Cuerpo de transferencia con ruta y acción de consulta. | Cero envíos. `INVALID_SOAP_OPERATION`, `Client` y `NOT_SENT`. |
| E02 · Entrada inválida | Ruta inexistente, `GET`, tipo JSON o [XML truncado](examples/WS_Transferencia/xml_truncado_req.xml). | `404`, `405`, `415` y `400` respectivamente. Cuerpo vacío y cero envíos por solicitud. |

## Requerimientos no funcionales

| Requerimiento | Implementación |
|---|---|
| Certeza técnica | Una invocación al puerto por admisión. Reintentos y redirecciones desactivados. Un fallo de transporte que deja incierto el envío produce `UNKNOWN`. |
| Capacidad | Ventana deslizante de un segundo, en memoria y con admisión atómica por instancia. Transferencias y consultas consumen el mismo cupo B2B, dentro de los 50 TPS compartidos por los canales nuevos. Un fallo posterior a la admisión conserva el consumo. |
| Ventana monetaria | Bloquea transferencias desde las 23:00 inclusive hasta las 01:30 exclusive en la zona configurada. Antes de medianoche la apertura pertenece al día siguiente. Las consultas aplican el cupo durante la ventana. |
| Aislamiento | Dos pools acotados con tiempos independientes de adquisición, conexión y respuesta. Los recursos HTTP se cierran al detener Spring. |
| Fidelidad | Paso directo de bytes, estado HTTP de origen y cabeceras acordadas. Los ejemplos de negocio se validan contra el XSD incluido en cada WSDL. |
| Trazabilidad | Logs con operación, duración, estado HTTP, resultado técnico y certeza cuando aplica. La correlación se coloca en el MDC y se retira al terminar. Se excluyen cuerpos, números de cuenta, credenciales y datos personales. |
| Operabilidad | HTTP en loopback y parámetros externos. El perfil `local` permite fijar el reloj de las políticas mientras el cliente HTTP mide sus tiempos con el reloj real. |

## Configuración de la demo

| Parámetro | Predeterminado | Unidad o formato | Ejemplo |
|---|---|---|---|
| `server.address` | `127.0.0.1` | IPv4 de loopback | `src/main/resources/application.yml` |
| `server.port` | `8081` | Puerto TCP | `--server.port=8081` |
| `connector.core.base-url` | `http://127.0.0.1:1080` | Origen HTTP | `--connector.core.base-url=http://127.0.0.1:1080` |
| `connector.core.connect-timeout` | `1s` | Duración positiva | `--connector.core.connect-timeout=1s` |
| `connector.core.pool-acquire-timeout` | `500ms` | Duración positiva | `--connector.core.pool-acquire-timeout=500ms` |
| `connector.core.response-timeout` | `8s` | Duración positiva | `--connector.core.response-timeout=8s` |
| `connector.core.transfer.max-connections` | `4` | Conexiones positivas | `--connector.core.transfer.max-connections=4` |
| `connector.core.query.max-connections` | `4` | Conexiones positivas | `--connector.core.query.max-connections=4` |
| `connector.quota.requests-per-second` | `10` | Admisiones por segundo de `1` a `50` | `--connector.quota.requests-per-second=1` |
| `connector.window.zone` | `America/Guayaquil` | Zona IANA | `--connector.window.zone=America/Guayaquil` |
| `spring.profiles.active` | Perfil predeterminado | Nombre de perfil | `--spring.profiles.active=local` |
| `connector.demo.fixed-instant` | Reloj del sistema | Instante ISO 8601, opcional en perfil `local` | `--connector.demo.fixed-instant=2026-12-13T15:15:00Z` |

Al arrancar se validan las duraciones, los tamaños de pool, el cupo, el origen HTTP, la zona y el instante. El origen admite un `/` final. Con reloj fijo, reinicia el conector para recuperar el cupo durante los recorridos manuales. El reloj de Windows conserva su propio tiempo.

## Compilar y probar en Windows PowerShell

Ejecuta desde `core-connector/`. El proyecto usa Java 25 LTS, Spring Boot 4.2.0 y Maven Wrapper 3.3.4 con la distribución Apache Maven 3.10.3. [Documentación de Maven Wrapper](https://maven.apache.org/tools/wrapper/)

```powershell
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd clean compile
.\mvnw.cmd clean package
.\mvnw.cmd test
.\mvnw.cmd verify '-DskipUnitTests=true'
.\mvnw.cmd clean verify
```

El JAR ejecutable queda en `target/core-connector.jar`. Surefire ejecuta `*Test` en `test`. Failsafe ejecuta `*IT` en `integration-test` y valida sus resultados en `verify`. `skipUnitTests` vale `false` por defecto y se aplica solo a Surefire. `clean package` ejecuta las unitarias. `clean verify` ejecuta ambas suites.

Los reportes XML y de texto quedan en `target/surefire-reports/` y `target/failsafe-reports/`. Las pruebas automáticas usan un reloj controlado y dobles en memoria. Las integraciones usan MockMvc en el proceso de pruebas, sin abrir puertos ni iniciar el simulador. Los recursos de ejemplo se copian desde `examples/` y `contracts/` al classpath de pruebas.

### Unitarias con JUnit Jupiter

| Prueba | Arrange | Act | Assert |
|---|---|---|---|
| `bloqueaTransferenciaDesdeLas2300` | Reloj a las 23:00 en Guayaquil. | Evalúa la ventana. | Rechazo y apertura a las 01:30 del día siguiente. |
| `calculaReaperturaDelMismoDiaTrasMedianoche` | Reloj a las 00:45 en Guayaquil. | Evalúa la ventana. | Rechazo y apertura a las 01:30 del mismo día. |
| `admiteTransferenciaALas0130` | Reloj a las 01:30 en Guayaquil. | Evalúa la ventana. | Transferencia habilitada. |
| `liberaCupoAlVencerUnSegundo` | Cupo `1` con una admisión inicial. | Solicita cupo a los 999 ms y a los 1000 ms. | Rechazo con el vencimiento de la admisión y admisión al vencer. |
| `respetaCupoB2bConSolicitudesConcurrentes` | Cupo `2` y cuatro solicitudes de ambos flujos en una barrera. | Solicita admisión concurrente. | Dos admisiones, dos rechazos y dos llamadas al puerto. |
| `rechazaOperacionEnElBodyDistintaDeLaRuta` | Ruta y acción de consulta con XML de transferencia. | Valida la identidad SOAP. | `INVALID_SOAP_OPERATION` y `NOT_SENT`. |
| `rechazaDtdAntesDeValidarLaIdentidadSoap` | XML con DTD y acción ausente. | Procesa la entrada SOAP. | Rechazo del XML antes de evaluar la acción. |
| `conservaUnknownAnteUnFalloDeTransporteSinCerteza` | Transferencia admitida y doble que falla por E/S. | Ejecuta el caso de uso. | Una invocación, `CORE_TRANSPORT_ERROR`, `UNKNOWN`, `retryAt` omitido y cupo consumido. |
| `validaEjemplosContraElWsdl` × 2 | Un caso por WSDL con sus tres XML de negocio. | Valida el contenido del `Body` contra el XSD fuente. | XML válidos y QName, ruta y acción acordes al contrato. |

### Integración con MockMvc

| Prueba | Arrange y doble saliente | Act | Assert |
|---|---|---|---|
| `reenviaTransferenciaYConservaBytesYCorrelacionIT` | Hora habilitada. El doble captura el POST y responde `200` con el XML `00`. | Envía transferencia con acción entre comillas y correlación. | Un envío a la ruta monetaria, cabeceras y bytes conservados, correlación en el MDC y limpieza al terminar. |
| `bloqueaPorVentanaSinEnviarAlCoreIT` | Reloj a las 23:30 y doble que registra invocaciones. | Envía transferencia. | HTTP `500` con los QName y valores del Fault fuente. Cero envíos y cupo disponible. |
| `comparteElCupoYRechazaSinUnSegundoEnvioIT` | Cupo `1` y doble que responde con una consulta vacía. | Envía consulta y transferencia en el mismo instante. | Consulta `200`, transferencia `500` con Fault de cuota. Una consulta y cero transferencias. |
| `devuelveUnknownTrasTimeoutSinReenvioIT` | El doble registra el débito y simula de inmediato el vencimiento de la espera de respuesta. | Envía una transferencia y consulta después en la misma instancia. | Fault `UNKNOWN` sin `retryAt`, exactamente un envío monetario y evidencia en consulta. |
| `permiteConsultaNocturnaYConservaFaultDelCoreIT` | Hora nocturna. El doble responde `500` con un Fault de origen. | Envía consulta con correlación ausente. | Un envío de consulta, estado, tipo y bytes de origen, y el mismo UUID generado en envío y respuesta. |

## Arranque local

Usa uno de estos comandos desde `core-connector/`.

```powershell
.\mvnw.cmd spring-boot:run
java -jar .\target\core-connector.jar
```

Busca `Started CoreConnectorApplication` y el mensaje de Tomcat con el puerto HTTP. Desde otra terminal, un `GET` a una ruta habilitada comprueba que responde el conector. El resultado esperado es `405` con `Allow: POST` y `X-Correlation-Id`.

```powershell
curl.exe --include --max-time 5 http://127.0.0.1:8081/soap/WS_Transferencia
```

Detén cada proceso en su terminal con `Ctrl+C`. Si Windows pide confirmar el fin del trabajo por lotes de Maven Wrapper, responde `S` en una consola en español o `Y` en una consola en inglés.

## Recorridos manuales con core-mock

Estas comprobaciones requieren el JAR de `core-mock`. Usa procesos recién iniciados con la configuración base para cada escenario, salvo los que conservan el débito. Los siguientes comandos de arranque del simulador se ejecutan desde su módulo. Los del conector y los de `curl.exe` se ejecutan desde `core-connector/`.

En la primera terminal, configura el simulador base. El instante fijo hace coincidir el día del débito con `consulta-request.xml`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
```

En la segunda terminal, arranca el conector base. El instante corresponde a las 10:15 en Guayaquil.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z
```

En la tercera terminal, carga la función y las rutas. Cada llamada realiza un POST y espera hasta 12 s.

```powershell
$base = 'http://127.0.0.1:8081'
$rutaT = '/soap/WS_Transferencia'
$rutaC = '/soap/WS_ConsultaTransferencia'
$accionT = 'urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia'
$accionC = 'urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia'
$xmlT = '.\examples\WS_Transferencia\transferencia_req.xml'
$xmlC = '.\examples\WS_ConsultaTransferencia\consulta_req.xml'

function Invoke-ConnectorSoap {
    param([string]$Ruta, [string]$Accion, [string]$Archivo, [string]$Id)

    curl.exe --silent --show-error --include --retry 0 --max-time 12 `
        --request POST "$base$Ruta" `
        --header 'Content-Type: text/xml; charset=UTF-8' `
        --header "SOAPAction: $Accion" `
        --header "X-Correlation-Id: $Id" `
        --data-binary "@$Archivo"
}
```

Si cambias `server.port`, ajusta `$base`. En cada caso verifica el estado HTTP, la correlación y el cuerpo indicados en la tabla de casos de uso.

### T01 y C01

Con la configuración base, envía una transferencia y verifica que la consulta de la misma instancia devuelve la referencia asignada.

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t01'
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-t01-consulta'
```

Para C01, conserva el simulador con el débito y reinicia el conector a las 23:30 del día 13 en Guayaquil. La consulta debe seguir disponible con la referencia de T01.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-14T04:30:00Z
```

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c01'
```

### T02 y T03

Para T02, usa el conector base y arranca el simulador con `GENERAL_ERROR`. Verifica HTTP `200` con código `99` y referencia ausente.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=GENERAL_ERROR --fixed-instant=2026-12-13T15:15:00Z
```

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t02'
```

Para T03, inicia el simulador base y cambia el conector a las 23:30 del día 12 en Guayaquil. Verifica la apertura a las 01:30 del día 13 y cero transferencias en el contador del simulador.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T04:30:00Z
```

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t03'
```

### T04 y C03

Inicia el simulador base y fija el cupo en `1`. La primera consulta consume el cupo. El simulador debe registrar una consulta y cero transferencias al terminar la secuencia.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.quota.requests-per-second=1
```

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-cupo-consumido'
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t04'
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c03'
```

### T05 y T06

En T05, configura 15 s de demora en el simulador y 8 s de espera de respuesta en el conector. Ejecuta los arranques en sus terminales.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z
```

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.core.response-timeout=8s
```

El Fault debe llegar aproximadamente a los 8 s con `CORE_RESPONSE_TIMEOUT` y `UNKNOWN`. Consulta la misma instancia y verifica el débito. En la consola del simulador, comprueba exactamente una invocación a `WS_Transferencia`.

```powershell
$tiempo = [Diagnostics.Stopwatch]::StartNew()
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t05'
$tiempo.Stop()
"Segundos hasta el Fault: $($tiempo.Elapsed.TotalSeconds)"
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-t05-consulta'
```

Para T06, detén el simulador y conserva el conector en horario habilitado con cupo. Verifica `CORE_TRANSPORT_ERROR`, `UNKNOWN` y `retryAt` omitido.

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t06'
```

### C02 y C04

Para C02, arranca el simulador base sin débitos y usa el conector base. Para C04, reinicia el simulador con el error de consulta activado. El conector debe entregar el Fault de origen con HTTP `500`.

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c02'
```

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --query-error=true --fixed-instant=2026-12-13T15:15:00Z
```

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c04'
```

### E01 y E02

Usa ambos procesos base. Verifica el Fault `Client` de E01, los cuatro estados HTTP de E02 y que los contadores del simulador quedan en cero.

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlT 'demo-e01'
Invoke-ConnectorSoap '/soap/Inexistente' $accionT $xmlT 'demo-e02-ruta'
curl.exe --include --max-time 12 --request GET "$base$rutaT" --header 'X-Correlation-Id: demo-e02-metodo'
curl.exe --include --max-time 12 --request POST "$base$rutaT" --header 'Content-Type: application/json' --header 'X-Correlation-Id: demo-e02-tipo' --data-binary '{}'
Invoke-ConnectorSoap $rutaT $accionT '.\examples\WS_Transferencia\xml_truncado_req.xml' 'demo-e02-xml'
```

## Resultados verificados en Windows

La compilación y el empaquetado resolvieron Spring Boot 4.2.0 y Apache HttpClient 5.6.5 con Java 25.0.5.0.3 y Maven Wrapper sobre Apache Maven 3.10.3. Las dos suites pasaron por separado y juntas. El reporte de `clean verify` registró 10 casos unitarios y 5 de integración, con cero fallos, errores y omisiones. Se compararon los SHA-256 de los cuatro contratos fuente antes y después de la implementación.

Se comprobó el arranque en `127.0.0.1:8081` con ambos métodos. Estos fueron los comandos del perfil local usados en la comprobación.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.quota.requests-per-second=1
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T04:30:00Z --connector.quota.requests-per-second=1
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=local' '-Dspring-boot.run.arguments=--connector.demo.fixed-instant=2026-12-13T04:30:00Z --connector.quota.requests-per-second=1'
```

Con `curl.exe` se observaron T03, T06, E01 y los cuatro rechazos de E02. Una segunda transferencia tras T06 recibió el Fault de cuota con `retryAt=2026-12-13T10:15:01-05:00`. También se verificó el rechazo de `OPTIONS` y `TRACE` con `405`, `Allow: POST` y correlación en una ruta habilitada.

El JAR de `core-mock` estaba ausente en el directorio del ejercicio. Quedaron pendientes los recorridos que requieren el simulador, incluida la medición de los 8 s de T05 y la recuperación del débito en esa instancia. La integración de T05 verificó la clasificación `UNKNOWN`, una sola invocación monetaria y la consulta de la evidencia registrada por el doble.
