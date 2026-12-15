# core-adapter

API System interna del arquetipo de pagos de Banco Internacional. Expone `POST` y `GET /internal/v1/transfers` en REST/JSON y consume SOAP 1.1 a través de `core-connector`.

## Arquitectura

```mermaid
flowchart LR
    E[transfer-executor] -->|REST JSON| A[core-adapter]
    F[Flujo de pagos · conciliación] -->|REST JSON| A
    A -->|SOAP 1.1| C[core-connector]
    C -->|SOAP 1.1| M[core-mock]
```

Spring MVC valida la entrada y establece la correlación. Los casos de uso ejecutan la instrucción o solicitan la evidencia. El puerto `CoreConnector` intercambia tipos Java del dominio. Su adaptador escribe SOAP document/literal, recupera el estado, el tipo de contenido y los bytes HTTP y valida la evidencia. La configuración compone esas dependencias y cierra el cliente HTTP al detener Spring.

`domain/` contiene cuentas, importes, fechas y evidencia. `application/` interpreta la evidencia de ejecución y determina su certeza. `infrastructure/inbound/` implementa REST y Problem Details. `infrastructure/outbound/` contiene el cliente y los mapeadores SOAP. El conector administra la ventana y el cupo B2B. El flujo de pagos decide y persiste el estado de la orden. Ante `UNKNOWN`, registra `PENDING_RECONCILIATION` y usa la consulta para obtener evidencia por cuenta y día.

### Contratos

El [OpenAPI vigente](contracts/core-adapter.openapi.yaml) define la API REST con base relativa `/`. Allí están los cuerpos completos de `200`, `400`, `429`, `500`, `502`, `503` y `504` para las operaciones que los declaran. Usa el ejemplo de respuesta de cada escenario y sustituye su `correlationId` por el de la petición. [Ejemplos por operación](examples/README.md)

| Operación REST | Ruta SOAP y acción | Fuente SOAP relativa a `core-adapter/` |
|---|---|---|
| `POST /internal/v1/transfers` | `POST /soap/WS_Transferencia` · `urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia` | [../core-connector/contracts/core/WS_Transferencia.wsdl](../core-connector/contracts/core/WS_Transferencia.wsdl) |
| `GET /internal/v1/transfers` | `POST /soap/WS_ConsultaTransferencia` · `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia` | [../core-connector/contracts/core/WS_ConsultaTransferencia.wsdl](../core-connector/contracts/core/WS_ConsultaTransferencia.wsdl) |
| Ventana nocturna | Fault HTTP `500` | [../core-connector/contracts/connector/CORE_NIGHT_WINDOW.soap.xml](../core-connector/contracts/connector/CORE_NIGHT_WINDOW.soap.xml) |
| Cuota B2B | Fault HTTP `500` | [../core-connector/contracts/connector/CORE_TPS_QUOTA_EXCEEDED.soap.xml](../core-connector/contracts/connector/CORE_TPS_QUOTA_EXCEEDED.soap.xml) |

Maven incorpora los dos WSDL canónicos al JAR. El adaptador compila sus XSD una vez y los usa para validar las respuestas de negocio. Las pruebas leen los WSDL y Faults desde `connector.contracts.dir`, relativo a `${project.basedir}`, y validan las operaciones salientes con esos XSD.

### Casos de uso

El POST acepta cuentas e importe como cadenas JSON, moneda `USD` y código de banco opcional. Para una transferencia interna, omite `destinationBankCode`. El GET recibe `sourceAccount` y `date` en la URL. La fecha representa el día calendario de `America/Guayaquil` y se transmite como `AAAA-MM-DD`.

| Caso | Condición | Respuesta REST |
|---|---|---|
| E01 | SOAP de ejecución `00` | `200 EXECUTION_CONFIRMED` con `coreCode="00"` y `coreReference` cuando el core la informa |
| E02 | Datos de ejecución inválidos | `400 INVALID_REQUEST` y cero invocaciones salientes |
| E03 | Ventana nocturna, `NOT_SENT` y fecha válida | `503 NOT_SENT`, `CORE_NIGHT_WINDOW` y `retryAt` original |
| E04 | Cuota agotada, `NOT_SENT` y fecha válida | `429 NOT_SENT`, `CORE_TPS_QUOTA_EXCEEDED` y `retryAt` original |
| E05 | Operación SOAP incompatible, `NOT_SENT` | `500 NOT_SENT` e `INVALID_SOAP_OPERATION` |
| E06 | SOAP de ejecución `99` | `500 UNKNOWN`, `CORE_GENERAL_ERROR` y `coreCode="99"` |
| E07 | Fault genérico del core | `500 UNKNOWN` y `CORE_SOAP_FAULT` |
| E08 | Fallo de transporte | `502 UNKNOWN` y `CORE_TRANSPORT_ERROR` |
| E09 | SOAP inesperado, inválido o incompleto | `502 UNKNOWN` e `INVALID_SOAP_RESPONSE` |
| E10 | Vence la espera del conector o del adaptador | `504 UNKNOWN` con `CORE_RESPONSE_TIMEOUT` o `CONNECTOR_RESPONSE_TIMEOUT` |
| C01 | Consulta con coincidencias | `200` con las transferencias en el orden del core y `Cache-Control: no-store` |
| C02 | Consulta con contenedor SOAP vacío | `200` con `{"transfers":[]}` y `Cache-Control: no-store` |
| C03 | Filtros ausentes o inválidos | `400 INVALID_REQUEST` y cero invocaciones salientes |
| C04 | Consulta rechazada por cuota | `429 CORE_TPS_QUOTA_EXCEEDED` con `retryAt` original |
| C05 | Operación de consulta incompatible | `500 INVALID_SOAP_OPERATION` |
| C06 | Dependencia inválida, Fault genérico o fallo de transporte | `502` con `INVALID_SOAP_RESPONSE`, `CORE_SOAP_FAULT` o `CORE_TRANSPORT_ERROR` |
| C07 | Vence la espera durante una consulta | `504` con `CORE_RESPONSE_TIMEOUT` o `CONNECTOR_RESPONSE_TIMEOUT` |

Los éxitos usan `application/json`. Los errores usan `application/problem+json` con `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId`. Los rechazos diferibles incluyen `retryAt`. `outcome` expresa la certeza de una ejecución. `coreCode` conserva el `99` en el error general y el `00` en la confirmación.

### Requerimientos no funcionales

| Requerimiento | Comportamiento |
|---|---|
| Consistencia API First | La validación precede a cualquier llamada saliente y traduce también los errores de lectura y de parámetros a `400 INVALID_REQUEST`. |
| Resiliencia monetaria | Cada POST válido genera como máximo una llamada. El cliente HTTP tiene desactivados los reintentos y las redirecciones. |
| Tiempo de espera | El cliente usa una espera de respuesta configurable de `12s` en la demo. El conector tiene `8s` para esperar al core y devolver su Fault técnico. |
| Fidelidad | Cuentas y códigos mantienen los ceros iniciales. El importe usa `BigDecimal` y notación decimal ordinaria. Las fechas de evidencia y reintento conservan su desplazamiento. |
| SOAP | El lector deshabilita DTD, entidades y recursos externos. Se comprueba que `Body` contenga una única operación o Fault y se contrasta con el estado y el tipo de contenido HTTP. |
| Trazabilidad | `X-Correlation-Id` se conserva o se genera si falta. Viaja al conector y vuelve en la respuesta REST. Una cabecera vacía o repetida produce `400` con un identificador generado. |
| Registros | La aplicación registra operación, duración, estado, resultado o motivo y correlación. Limpia el MDC al terminar. La configuración desactiva el registro HTTP de acceso y transporte y la salida detallada de peticiones. |
| Operabilidad | Los procesos locales se ejecutan por HTTP en loopback. El JAR incluye el runtime de Spring y ambos WSDL. |

## Usar el adaptador como plantilla

1. Define primero el OpenAPI de la nueva API. Declara métodos, rutas, esquemas, `X-Correlation-Id` y estados HTTP con ejemplos sintéticos de éxito y error. [Contrato REST del adaptador](contracts/core-adapter.openapi.yaml)
2. Implementa los tipos y las reglas de negocio en `domain/` y los casos de uso en `application/`. Declara allí un puerto con tipos del dominio. Implementa la entrada REST en `infrastructure/inbound/` y conecta el puerto a su implementación desde `configuration/`. [Puerto CoreConnector](src/main/java/ec/com/bancointernacional/coreadapter/application/CoreConnector.java)
3. Implementa la adaptación al legado en `infrastructure/outbound/`. Para SOAP, toma la ruta y `SOAPAction` del WSDL canónico del proveedor. Contrasta los nombres calificados, el orden y los tipos de los elementos con el XSD. Incluye ejemplos de petición, respuesta y Fault. [Contratos SOAP del conector](../core-connector/contracts/)
4. Traduce los errores a Problem Details con un `reasonCode` estable. En operaciones monetarias, devuelve `NOT_SENT` solo con evidencia de un rechazo previo al envío y `UNKNOWN` si pudo haber despacho y el resultado sigue incierto. Configura el cliente monetario con los reintentos automáticos desactivados y permite que el flujo de pagos consulte la evidencia tras un timeout. Propaga `X-Correlation-Id` y limita los registros a datos operativos como la duración, el resultado y la correlación.
5. Escribe pruebas con Arrange, Act y Assert y dobles deterministas. Verifica los mapeos contra los contratos y cubre ejecución exitosa, entrada inválida con cero llamadas salientes y timeout monetario con `UNKNOWN` y un solo envío. Comprueba que la consulta recupere la evidencia del débito después del timeout y ejecuta las suites con Maven Wrapper. [Compilación y pruebas](#compilación-y-pruebas-en-windows-powershell)

## Configuración local

Los valores predeterminados están en [application.yml](src/main/resources/application.yml). Los argumentos `--propiedad=valor` permiten ajustarlos al arrancar.

| Propiedad | Predeterminado | Formato y ejemplo |
|---|---|---|
| `server.address` | `127.0.0.1` | Dirección de escucha · `--server.address=127.0.0.1` |
| `server.port` | `8082` | Puerto TCP · `--server.port=8082` |
| `adapter.connector.base-url` | `http://127.0.0.1:8081` | Origen HTTP de `core-connector` · `--adapter.connector.base-url=http://127.0.0.1:8081` |
| `adapter.connector.connect-timeout` | `1s` | Duración positiva · `--adapter.connector.connect-timeout=1s` |
| `adapter.connector.response-timeout` | `12s` | Duración positiva · `--adapter.connector.response-timeout=12s` |

El conector configura la URL del simulador con su propiedad `connector.core.base-url`. La consola de Spring indica el perfil activo o predeterminado y el puerto de Tomcat.

## Compilación y pruebas en Windows PowerShell

Ejecuta los comandos desde `core-adapter/`, dentro del repositorio que contiene también `core-connector/`. El proyecto usa Java 25 LTS, Spring Boot 4.2.0 y Apache Maven 3.10.3 con Maven Wrapper.

```powershell
Set-Location .\core-adapter  # Desde la raíz del repositorio
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd clean compile
.\mvnw.cmd clean package
.\mvnw.cmd test
.\mvnw.cmd verify '-DskipUnitTests=true'
.\mvnw.cmd clean verify
Get-Item -LiteralPath .\target\core-adapter.jar
```

| Comando | Resultado esperado |
|---|---|
| `java -version` y `curl.exe --version` | Muestran el JDK 25 y el cliente para las peticiones manuales. |
| `.\mvnw.cmd -version` | Comprueba la distribución 3.10.3 del Wrapper y el JDK que utiliza. |
| `.\mvnw.cmd clean compile` | Limpia, resuelve dependencias y compila el módulo. |
| `.\mvnw.cmd clean package` | Compila, ejecuta Surefire y genera `target/core-adapter.jar`. |
| `.\mvnw.cmd test` | Ejecuta las 9 pruebas `*Test` con Surefire. |
| `.\mvnw.cmd verify '-DskipUnitTests=true'` | Ejecuta las 5 pruebas `*IT` con Failsafe en `integration-test` y comprueba su resultado en `verify`. |
| `.\mvnw.cmd clean verify` | Ejecuta ambas suites desde una compilación limpia y genera el JAR. |

Los reportes de Surefire se encuentran en `target/surefire-reports/` y los de Failsafe en `target/failsafe-reports/`. Las pruebas usan datos sintéticos y dobles en memoria. La integración usa `MockMvc` con validación, correlación, casos de uso y mapeadores reales y cuenta las invocaciones al transporte del conector.

| Prueba unitaria | Verificación |
|---|---|
| `mapeaTransferenciaInternaSinCodigoDeBanco` | XML válido con cuentas completas e importe `125.50` para una transferencia interna. |
| `rechazaImporteCero` | Rechaza `0.00`. |
| `rechazaImporteConTresDecimales` | Rechaza `125.501`. |
| `clasificaCodigo99ComoUnknown` | `500 UNKNOWN` y `coreCode="99"`. |
| `mapeaCuotaDeConsultaConRetryAt` | `429` de consulta con fecha canónica y los campos de consulta. |
| `clasificaFaultTemporalIncompletoComoRespuestaInvalida` | `502 UNKNOWN` al retirar `retryAt` del Fault canónico de ventana. |
| `mapeaOperacionSoapIncompatibleComoNotSent` | `500 NOT_SENT` por operación incompatible. |
| `devuelveListaVaciaEnConsultaValida` | Lista vacía para un contenedor SOAP vacío. |
| `clasificaTimeoutLocalSinReenvio` | `504 CONNECTOR_RESPONSE_TIMEOUT` y una invocación al transporte. |

| Prueba de integración | Verificación |
|---|---|
| `ejecutaTransferenciaInterbancariaYPropagaCorrelacionIT` | XML validado con XSD, ruta, acción SOAP, correlación y JSON `200` completo. |
| `devuelveNotSentPorVentanaConRetryAtOriginalIT` | Problem Details `503` con fecha canónica y una invocación. |
| `devuelveUnknownPorTimeoutDelCoreSinReenvioIT` | Problem Details `504` con `CORE_RESPONSE_TIMEOUT` y una invocación. |
| `consultaPorCuentaYFechaYConservaRegistrosIT` | Filtros SOAP validados con XSD, dos registros ordenados con desplazamiento y `no-store`. |
| `rechazaEntradaRestInvalidaSinInvocarAlConectorIT` | `400` para campos inválidos, tipo de contenido incompatible, JSON mal formado y filtros inválidos con cero invocaciones. |

Puedes iniciar el adaptador con cualquiera de los siguientes comandos. Detén el proceso con `Ctrl+C`.

```powershell
.\mvnw.cmd spring-boot:run
java -jar .\target\core-adapter.jar
```

`spring-boot:run` arranca desde las clases que compila Maven. `java -jar` arranca el artefacto empaquetado.

## Pruebas manuales con la cadena completa

Usa una terminal para cada proceso y otra para las peticiones. Espera la confirmación de disponibilidad de cada proceso. Para cada variante, inicia procesos nuevos y reutiliza la misma instancia del simulador en los pasos que consultan el débito previo. Los comandos del simulador requieren el JAR provisto de `core-mock`.

### Arranque base

En `core-mock/`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
```

En `core-connector/`.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z
```

En `core-adapter/`.

```powershell
java -jar .\target\core-adapter.jar --server.port=8082 --adapter.connector.base-url=http://127.0.0.1:8081
```

El instante fijo del 13 de diciembre de 2026 a las 10:15 de Guayaquil alinea la ejecución con la fecha de consulta. Si cambias puertos, ajusta la URL del conector, la del core y `$url` según el tramo afectado.

En la terminal de peticiones, desde `core-adapter/`, carga estas funciones. `--include` muestra el estado y las cabeceras y `--max-time 20` deja margen sobre los `12s` del adaptador.

```powershell
$url = 'http://127.0.0.1:8082/internal/v1/transfers'

function Invoke-TransferDemo {
    param([string]$Id, [string]$File = '.\examples\executeTransfer\transferencia_interbancaria_req.json')

    curl.exe --silent --show-error --include --retry 0 --max-time 20 `
        --request POST "$url" `
        --header 'Content-Type: application/json' `
        --header "X-Correlation-Id: $Id" `
        --data-binary "@$File"
}

function Invoke-QueryDemo {
    param([string]$Id, [string]$Date = '2026-12-13')

    curl.exe --silent --show-error --include --retry 0 --max-time 20 `
        --get "$url" `
        --header "X-Correlation-Id: $Id" `
        --data-urlencode 'sourceAccount=00001234' `
        --data-urlencode "date=$Date"
}
```

El POST interbancario usa [transferencia_interbancaria_req.json](examples/executeTransfer/transferencia_interbancaria_req.json) con origen `00001234`, destino `00102030`, banco `002` e importe `125.50` USD. El POST inválido usa [transferencia_invalida_req.json](examples/executeTransfer/transferencia_invalida_req.json). En cada llamada comprueba `X-Correlation-Id` y, si aplica, el `correlationId` del problema. Compara el cuerpo según la operación, el código HTTP y el motivo. [Ejemplos de respuesta](examples/README.md)

### E01, C01, C02, E02 y C03 con el arranque base

Para E01 y C01 ejecuta ambas peticiones contra el mismo simulador. Espera `200 EXECUTION_CONFIRMED`, luego `200` con la misma referencia y `Cache-Control: no-store`.

```powershell
Invoke-TransferDemo 'demo-e01'
Invoke-QueryDemo 'demo-c01'
```

Para C02 arranca otra instancia base y consulta antes de transferir. El resultado esperado es `200` con `{"transfers":[]}` y `Cache-Control: no-store`.

```powershell
Invoke-QueryDemo 'demo-c02'
```

Para E02 y C03 usa el arranque base. Espera `400 INVALID_REQUEST` y cero invocaciones al conector para las dos peticiones.

```powershell
Invoke-TransferDemo 'demo-e02' '.\examples\executeTransfer\transferencia_invalida_req.json'
Invoke-QueryDemo 'demo-c03' '2026-02-30'
```

### E03 · Ventana nocturna

Inicia el simulador y el adaptador con los comandos base y usa este arranque para el conector. Corresponde a las 23:30 del 12 de diciembre en Guayaquil.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T04:30:00Z
```

```powershell
Invoke-TransferDemo 'demo-e03'
```

Espera `503 NOT_SENT`, `CORE_NIGHT_WINDOW` y `retryAt=2026-12-13T01:30:00-05:00`. Comprueba cero transferencias en el contador del simulador.

### E04 y C04 · Cuota agotada

Usa simulador y adaptador base. Arranca el conector con cupo `1` y reserva la primera llamada para consumirlo.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.quota.requests-per-second=1
```

```powershell
Invoke-QueryDemo 'demo-ocupa-cupo'
Invoke-TransferDemo 'demo-e04'
Invoke-QueryDemo 'demo-c04'
```

La primera consulta devuelve `200`. La transferencia devuelve `429 NOT_SENT` y la segunda consulta devuelve su Problem Details `429`. Ambos problemas llevan `CORE_TPS_QUOTA_EXCEEDED` y `retryAt=2026-12-13T10:15:01-05:00`. Comprueba una consulta y cero transferencias en el simulador.

### E06 · Código general del core

Usa el conector y el adaptador base y arranca el simulador con el escenario `GENERAL_ERROR`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=GENERAL_ERROR --fixed-instant=2026-12-13T15:15:00Z
```

```powershell
Invoke-TransferDemo 'demo-e06'
```

Espera `500 UNKNOWN`, `CORE_GENERAL_ERROR` y `coreCode="99"`. Comprueba una invocación de transferencia en el simulador.

### E08 y C06 · Fallo de transporte o Fault de consulta

Usa el conector y el adaptador base. Detén el simulador con `Ctrl+C` y ejecuta ambas peticiones. Espera `502 CORE_TRANSPORT_ERROR` en las dos. Para la ejecución, el resultado es `UNKNOWN`.

```powershell
Invoke-TransferDemo 'demo-e08'
Invoke-QueryDemo 'demo-c06-transporte'
```

Para C06 con Fault genérico, usa el conector y adaptador base y reinicia el simulador con error de consulta. Espera `502 CORE_SOAP_FAULT`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --query-error=true --fixed-instant=2026-12-13T15:15:00Z
```

```powershell
Invoke-QueryDemo 'demo-c06-fault'
```

### E10 · Timeout ambiguo con débito registrado

Arranca el simulador con `AMBIGUOUS_TIMEOUT`, el conector local con espera de `8s` y el adaptador con `12s`.

```powershell
# Terminal de core-mock
java -jar .\target\core-mock.jar --port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z

# Terminal de core-connector
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.core.response-timeout=8s

# Terminal de core-adapter
java -jar .\target\core-adapter.jar --adapter.connector.response-timeout=12s
```

Ejecuta la transferencia una vez y consulta la misma instancia después de recibir el error.

```powershell
$tiempo = [Diagnostics.Stopwatch]::StartNew()
Invoke-TransferDemo 'demo-e10'
$tiempo.Stop()
"Segundos hasta el error HTTP: $($tiempo.Elapsed.TotalSeconds)"
Invoke-QueryDemo 'demo-e10-consulta'
```

Espera `504 UNKNOWN` con `CORE_RESPONSE_TIMEOUT` cerca de los `8s` y luego `200` con evidencia del débito. Comprueba exactamente una llamada a `WS_Transferencia` en el contador de `core-mock`. `WS_ConsultaTransferencia` tiene su contador propio.

### Variantes con un doble de `core-connector`

Las variantes de la tabla se pueden provocar con una respuesta controlada para la petición indicada. Los ejemplos de `500`, `502` y `504` del [OpenAPI](contracts/core-adapter.openapi.yaml) especifican el cuerpo esperado.

| Escenario | Estímulo en la frontera del conector | Verificación |
|---|---|---|
| E05 y C05 | Fault HTTP `500` [INVALID_SOAP_OPERATION](src/test/resources/soap/operacion-incompatible.xml) para el POST o GET. | POST `500 NOT_SENT` verificado por la unitaria. GET `500` con los campos de consulta. |
| E07 | Fault SOAP 1.1 genérico HTTP `500` frente al POST. | `500 UNKNOWN` con `CORE_SOAP_FAULT`. |
| E09 y C06 | HTTP `200` con XML truncado o con la otra operación. Para E09 también sirve el Fault de ventana sin `retryAt`. | `502 INVALID_SOAP_RESPONSE` y `UNKNOWN` en el POST. La unitaria de E09 retira `retryAt` en memoria. |
| E10 y C07 | [CORE_RESPONSE_TIMEOUT](src/test/resources/soap/timeout-core.xml) o vencimiento de la espera en el transporte del adaptador. | `504` con el motivo de la capa donde vence la espera. El POST lleva `UNKNOWN` y una sola invocación según las pruebas de timeout local y del core. |

## Resultados verificados en Windows

`java -version`, `curl.exe --version` y `.\mvnw.cmd -version` mostraron Java `25.0.5.0.3` LTS, curl `8.13.0` y Apache Maven `3.10.3` desde la distribución del Wrapper. Maven resolvió Spring Boot `4.2.0` y Apache HttpClient `5.6.5`. `clean compile`, `clean package`, `test`, `verify '-DskipUnitTests=true'` y `clean verify` terminaron correctamente. La verificación limpia registró **9 unitarias y 5 integraciones**, con cero fallos, errores y omisiones.

Se comprobó el arranque con `spring-boot:run` en el puerto de prueba `18083` y se obtuvo `400 INVALID_REQUEST` con `curl.exe` para una entrada inválida. El JAR también arrancó en `18082` con el conector en `18081`.

```powershell
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.arguments=--server.port=18083'
java -jar .\target\core-adapter.jar --server.port=18082 --adapter.connector.base-url=http://127.0.0.1:18081
```

El JAR oficial de `core-mock` faltaba en el entorno. Con los JAR del adaptador y del conector se verificaron por HTTP la validación de entrada, la ventana nocturna y el fallo de transporte. Un doble SOAP temporal en `18080` permitió comprobar la confirmación y la consulta, la lista vacía, la cuota, el código `99`, los Faults y las respuestas incompatibles. Se observó `504 CORE_RESPONSE_TIMEOUT` en `8,06 s` y `504 CONNECTOR_RESPONSE_TIMEOUT` en `1,29 s` al configurar `1s` en el adaptador. En ambos timeouts, la consulta posterior recuperó el débito sintético y el doble contó una sola invocación de transferencia. También se comprobó el rechazo de una redirección HTTP con una sola invocación al doble.

El artefacto generado es `core-adapter/target/core-adapter.jar` desde la raíz del repositorio.
