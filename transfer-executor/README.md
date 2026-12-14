# transfer-executor

API Process síncrona para ejecutar una orden aprobada. Expone `POST /internal/v1/payments/{paymentId}/executions`. El `paymentId` debe ser un UUID y el POST se envía sin cuerpo. El ejecutor usa `X-Correlation-Id` en toda la secuencia. Si el consumidor omite la cabecera, el ejecutor genera un UUID y lo devuelve en la respuesta.

## Arquitectura

| Módulo o capa | Responsabilidad |
|---|---|
| `domain` | Representa la identidad del intento, los datos de transferencia y la evidencia que permite distinguir confirmación, rechazo previo e incertidumbre. |
| `application` | Orquesta los puertos síncronos de reserva, marca, ejecución y cierre. Decide si procede repetir el cierre. |
| `adapters` y `configuration` | Validan el POST, transportan REST/JSON, cotejan las respuestas, construyen Problem Details y configuran los clientes HTTP. |
| `payment-store` | Decide si la orden admite una reserva y persiste la orden, el intento y el Outbox. Expone la consulta del estado vigente. |
| `core-adapter`, `core-connector`, `core-mock` | El adaptador traduce REST a SOAP. El conector aplica la ventana y el cupo. El mock simula el débito, la consulta y el timeout ambiguo. |

```mermaid
sequenceDiagram
    participant Cliente
    participant Ejecutor as transfer-executor
    participant Almacén as payment-store
    participant Adaptador as core-adapter
    Cliente->>Ejecutor: POST executions, sin cuerpo
    Ejecutor->>Almacén: POST attempts
    Almacén-->>Ejecutor: 201 PROCESSING y attemptId
    Ejecutor->>Almacén: PUT dispatch-marker
    Almacén-->>Ejecutor: 201 y possibleSendAt
    Ejecutor->>Adaptador: POST transfers
    Adaptador-->>Ejecutor: Confirmación, rechazo previo o resultado incierto
    Ejecutor->>Almacén: PUT result
    opt Respuesta ambigua o falla recuperable
        Ejecutor->>Almacén: Mismo PUT result una vez
    end
    Almacén-->>Ejecutor: Cierre 201 o repetición 200
    Ejecutor-->>Cliente: Estado confirmado y evidencia del intento
```

El flujo aplica los motivos de la operación POST del adaptador. `CORE_SOAP_FAULT` corresponde a HTTP `500`. El `502` del POST se limita a `CORE_TRANSPORT_ERROR` e `INVALID_SOAP_RESPONSE`. El esquema reutilizado por el GET también enumera `CORE_SOAP_FAULT`. Una combinación fuera del POST se registra como `CORE_ADAPTER_INVALID_RESPONSE`. [OpenAPI del ejecutor](contracts/transfer-executor.openapi.yaml) · [OpenAPI de payment-store](../payment-store/contracts/payment-store.openapi.yaml) · [OpenAPI de core-adapter](../core-adapter/contracts/core-adapter.openapi.yaml)

## Casos de uso

### CU01. Iniciar una ejecución

La aprobación y la elegibilidad se comprueban en la reserva de `payment-store`. El ejecutor verifica que `201` corresponda al pago solicitado, que esté `PROCESSING` y que el intento nuevo incluya una transferencia válida. Solo la confirmación de una marca nueva para ese intento permite invocar al adaptador.

| Escenario y tipo | Entrada y validación | HTTP, ejemplo y efecto observable |
|---|---|---|
| Reserva y marca nuevas · Positivo | UUID existente en `APPROVED` o `DEFERRED` elegible, correlación válida y cuerpo ausente. `201` en reserva y marca del mismo intento. | Continúa a CU02 con un intento reservado y `possibleSendAt`. [Ejemplo de reserva en el OpenAPI del almacén](../payment-store/contracts/payment-store.openapi.yaml) |
| Entrada inválida · Negativo | UUID inválido, cabecera múltiple o en blanco, o presencia de cuerpo. | `400 INVALID_REQUEST` con cero llamadas salientes. [JSON](examples/responses/solicitud-invalida.json) |
| Orden inexistente · Negativo | UUID sin orden en el almacén. | `404 PAYMENT_NOT_FOUND` con `paymentId`. [JSON](examples/responses/orden-inexistente.json) |
| Orden no reservable · Negativo | La orden está en un estado que impide otra reserva o aún debe esperar `retryAt`. | `409 PAYMENT_NOT_RESERVABLE` o `PAYMENT_RETRY_NOT_DUE`. El segundo conserva `retryAt`. Ambos detienen el envío. [Orden no reservable](examples/responses/orden-no-reservable.json) · [Diferimiento vigente](examples/responses/orden-aun-no-elegible.json) |
| Marca previa o intento inactivo · Negativo | La marca devuelve `200` con el `attemptId` válido y `possibleSendAt`, o `409 PAYMENT_ATTEMPT_NOT_ACTIVE`. | `409 PAYMENT_DISPATCH_ALREADY_MARKED` o `PAYMENT_ATTEMPT_NOT_ACTIVE`, con ambos UUID y cero llamadas al adaptador. [Marca previa](examples/responses/marca-existente.json) |
| Reserva o marca sin confirmar · Negativo | Respuesta fuera de contrato, error de transporte o almacén indisponible. | `502 PAYMENT_STORE_INVALID_RESPONSE` o `503 PAYMENT_STORE_UNAVAILABLE`. Incluye `attemptId` si ya se reservó y detiene el envío. [Almacén no disponible](examples/responses/almacen-no-disponible.json) |

### CU02. Ejecutar y registrar el resultado

Los datos provienen de la reserva. Cuentas, código de banco e importe se envían como texto, y el código de banco se omite cuando está ausente. Tras la llamada monetaria, el cierre requiere `200` o `201`, el mismo intento, el resultado equivalente y el estado correspondiente. En un reintento se conserva el cuerpo, los UUID y la correlación. Al cotejar un `retryAt`, se compara el instante y se devuelve el valor original del adaptador.

| Escenario y tipo | Entrada y validación | HTTP, ejemplo y efecto observable |
|---|---|---|
| Confirmación · Positivo | Adaptador `200 EXECUTION_CONFIRMED`, código `00` y referencia opcional. | `200 EXECUTED` tras [registrar la confirmación](examples/requests/resultado-confirmado.json). Una invocación monetaria. [JSON](examples/responses/ejecucion-confirmada.json) |
| Ventana o cupo · Rechazo de negocio | `503 CORE_NIGHT_WINDOW` o `429 CORE_TPS_QUOTA_EXCEEDED` con `NOT_SENT` y fecha válida. | `503` o `429`, `DEFERRED` y `retryAt`. Cero invocaciones a `WS_Transferencia`. [Ventana](examples/responses/ventana-nocturna.json) · [Cupo](examples/responses/cupo-agotado.json) |
| Operación SOAP incompatible · Rechazo definitivo | `500 INVALID_SOAP_OPERATION` con `NOT_SENT`. | `500 FAILED` tras confirmar el cierre. [Cuerpo de cierre](examples/requests/resultado-rechazo-soap.json) · [JSON](examples/responses/operacion-soap-incompatible.json) |
| Error general o Fault · Incierto | `500 CORE_GENERAL_ERROR` con `UNKNOWN` y código `99`, o `500 CORE_SOAP_FAULT` con `UNKNOWN`. | `500 PENDING_RECONCILIATION` tras el cierre. [Cuerpo de cierre para código 99](examples/requests/resultado-codigo-99.json) · [JSON](examples/responses/codigo-99.json) |
| Transporte o respuesta incompatible · Incierto | `502` contractual con `UNKNOWN`, respuesta inválida del adaptador o fallo de transporte después de la marca. | `502 PENDING_RECONCILIATION` con el motivo contractual, `CORE_ADAPTER_INVALID_RESPONSE` o `CORE_ADAPTER_TRANSPORT_ERROR`. [JSON](examples/responses/respuesta-core-invalida.json) |
| Timeout ambiguo · Incierto | `504 CORE_RESPONSE_TIMEOUT` o `CONNECTOR_RESPONSE_TIMEOUT` con `UNKNOWN`, o timeout de respuesta al esperar al adaptador. | `504 PENDING_RECONCILIATION`. Un nuevo POST recibe `409`. El timeout propio usa `CORE_ADAPTER_RESPONSE_TIMEOUT`. [Cuerpo de cierre para timeout del core](examples/requests/resultado-timeout.json) · [JSON](examples/responses/timeout.json) |
| Validación del adaptador · Negativo | `400 INVALID_REQUEST` contractual que precede al tramo SOAP. | `502 CORE_ADAPTER_REQUEST_REJECTED`. La orden conserva el intento marcado, consultable mediante ambos UUID. [JSON](examples/responses/solicitud-rechazada-adaptador.json) |
| Primera confirmación del cierre perdida · Recuperación | El siguiente `PUT` idempotente confirma el mismo resultado. | Devuelve el estado del cierre confirmado, como `200 EXECUTED`. Dos PUT de cierre como máximo y una llamada monetaria. [JSON](examples/responses/ejecucion-confirmada.json) |
| Cierre sin confirmar · Negativo | Rechazo definitivo o dos respuestas ambiguas al PUT. | `503 PAYMENT_RESULT_NOT_CONFIRMED` con ambos UUID. El cuerpo omite `paymentStatus` y `outcome`. [JSON](examples/responses/cierre-sin-confirmar.json) |
| Fallo propio · Negativo | Error interno al procesar una ejecución. | `500 TRANSFER_EXECUTOR_ERROR` con `paymentId` y consulta posterior en el almacén. |

Las respuestas satisfactorias usan `application/json`. Los errores usan `application/problem+json` y contienen `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId`. Los problemas asociados a un `paymentId` incluyen `instance` con la ruta de ejecución y agregan los identificadores y la evidencia que admite cada esquema. [Ejemplos del OpenAPI](examples/responses/)

El [JSON de alta](examples/requests/alta-orden.json) se envía a `payment-store`. Los [cuerpos de cierre](examples/requests/) del almacén se construyen según el resultado, incluidos `retryAt` para [ventana](examples/requests/resultado-ventana.json) y [cupo](examples/requests/resultado-cupo.json). Los ejemplos usan datos sintéticos.

## Requerimientos no funcionales

| Requerimiento | Implementación y verificación |
|---|---|
| Prevención de doble débito | La reserva transaccional identifica el intento. Solo `201` en la marca habilita un POST monetario. Los clientes desactivan reintentos automáticos y redirecciones. Los tests cuentan las llamadas y la demo comprueba el contador de `WS_Transferencia`. |
| Estado consultable | El ejecutor comunica el estado tras validar el cierre. El GET del almacén muestra el resultado, el intento y la versión. El almacén persiste el cierre y el Outbox en una transacción. |
| Incertidumbre posterior al posible envío | La evidencia incierta se registra como `UNKNOWN`. El GET muestra `PENDING_RECONCILIATION` y un nuevo POST recibe `409`. |
| Trazabilidad | La misma correlación acompaña cada llamada. El ejecutor registra operación, duración, HTTP, motivo y estado confirmado. Limpia el contexto de log al terminar y omite cuentas, datos personales, credenciales y cuerpos. |
| Presupuesto de espera | El conector espera `8s`, el adaptador `12s` y el ejecutor `16s` en la demo. El mock demora `15s` después de registrar el débito ambiguo. `curl.exe` admite `45s` para la ejecución y sus escrituras en el almacén. |
| Reutilización | Los OpenAPI, los ejemplos compartidos con las pruebas y los comandos de PowerShell permiten reproducir el flujo. |

## Configuración y construcción en Windows PowerShell

Versiones verificadas en Windows PowerShell `5.1` con `curl.exe` `8.13.0`. El proyecto usa Java `25.0.5.0.3` LTS, Maven Wrapper `3.3.4` con Apache Maven `3.10.3`, Spring Boot `4.2.0`, Spring MVC `7.1.0`, HttpClient `5.6.5` y JUnit Jupiter `6.1.3`. La demo usa HTTP en loopback sin autenticación y sin TLS.

| Propiedad | Propósito y formato | Valor predeterminado | Ejemplo de configuración al arrancar el JAR |
|---|---|---|---|
| `server.address` | Dirección local | `127.0.0.1` | `--server.address=127.0.0.1` |
| `server.port` | Puerto TCP | `8084` | `--server.port=18084` |
| `executor.payment-store.base-url` | Origen REST | `http://127.0.0.1:8083` | `--executor.payment-store.base-url=http://127.0.0.1:18083` |
| `executor.payment-store.connect-timeout` | Duración positiva para conexión y espera de una conexión del pool | `1s` | `--executor.payment-store.connect-timeout=1s` |
| `executor.payment-store.response-timeout` | Espera por respuesta | `3s` | `--executor.payment-store.response-timeout=3s` |
| `executor.core-adapter.base-url` | Origen REST | `http://127.0.0.1:8082` | `--executor.core-adapter.base-url=http://127.0.0.1:18082` |
| `executor.core-adapter.connect-timeout` | Duración positiva para conexión y espera de una conexión del pool | `1s` | `--executor.core-adapter.connect-timeout=1s` |
| `executor.core-adapter.response-timeout` | Espera por respuesta | `16s` | `--executor.core-adapter.response-timeout=16s` |

Ejecuta desde `transfer-executor/`.

```powershell
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd dependency:tree '-Dincludes=org.springframework.boot:*,org.springframework:spring-webmvc,org.apache.httpcomponents.client5:httpclient5,org.junit.jupiter:junit-jupiter'
.\mvnw.cmd clean compile
.\mvnw.cmd test
.\mvnw.cmd verify '-DskipUnitTests=true'
.\mvnw.cmd clean verify
.\mvnw.cmd clean package
```

El JAR ejecutable queda en `target/transfer-executor.jar`. Para arrancar el módulo, usa uno de estos comandos y espera el mensaje de disponibilidad de Tomcat. Detén el proceso con `Ctrl+C`.

```powershell
.\mvnw.cmd spring-boot:run
```

```powershell
java -jar .\target\transfer-executor.jar
```

### Pruebas automáticas

Surefire ejecuta los `*Test` con dobles síncronos de intercambio HTTP. Failsafe ejecuta los `*IT` con MockMvc y ambos puertos sustituidos en memoria. Las dos suites corren en el mismo proceso de pruebas de cada plugin, sin puertos, base de datos ni MockServer. `skipUnitTests` es `false` por defecto y solo configura Surefire.

| Unitarias | Preparación y verificación |
|---|---|
| `detieneEjecucionCuandoLaReservaEsRechazada` | Rechazo de reserva `409`. Conserva el motivo con una sola llamada al almacén. |
| `detieneEjecucionConMarcaExistente` | Recupera una marca `200` y se detiene antes del core. |
| `detieneEjecucionConMarcaIncierta` | Timeout en la marca. Solicita la marca una vez y detiene el flujo antes del core. |
| `proyectaDatosDeTransferenciaDesdeLaReserva` | Conserva cuentas e importe con ceros y moneda como texto. El JSON omite el banco opcional. |
| `difiereRechazoTemporalProbado` · 2 casos | Ventana y cupo con `retryAt`. Confirma el cierre devuelto en UTC y conserva el desplazamiento original al responder. |
| `registraRechazoSOAPDefinitivo` | Cierre `NOT_SENT` y `FAILED` tras `INVALID_SOAP_OPERATION`. |
| `conservaCodigo99ComoIncierto` | Guarda `UNKNOWN`, motivo y código `99`. |
| `clasificaTimeoutLocalDelAdaptador` | Guarda `UNKNOWN CORE_ADAPTER_RESPONSE_TIMEOUT` con una sola llamada monetaria. |
| `conservaIntentoAnteRechazoDeEntradaDelAdaptador` | El `400` del adaptador produce `CORE_ADAPTER_REQUEST_REJECTED` y conserva ambos UUID. |

| Integración con MockMvc | Preparación y verificación |
|---|---|
| `ejecutaOrdenHastaCierreConfirmadoIT` | `200 EXECUTED`, referencia, orden de las cuatro llamadas y correlación compartida. |
| `rechazaSolicitudConCuerpoIT` | `400` con Problem Details, correlación devuelta y cero llamadas salientes. |
| `exponeTimeoutTrasGuardarResultadoInciertoIT` | `504` posterior al cierre `UNKNOWN`, con los UUID y una llamada monetaria. |
| `reintentaCierreSinReenviarTransferenciaIT` | Simula una confirmación perdida y un cierre idempotente confirmado. Comprueba ambos PUT con el mismo intento y cuerpo, una reserva, una marca y un envío. |
| `devuelve503CuandoElCierreSigueInciertoIT` | Simula dos confirmaciones perdidas. Verifica ambos UUID, ausencia de estado en el problema y una sola llamada monetaria. |

## Demostración de punta a punta

### Arranque base

Usa una terminal de Windows PowerShell en cada carpeta y los JAR existentes de los módulos. Espera a que todos estén disponibles. Puedes revisar un puerto con `Test-NetConnection 127.0.0.1 -Port 8084`. Si cambias un puerto, ajusta la URL del consumidor correspondiente. Detén cada proceso de la demo con `Ctrl+C`.

| Carpeta | Comando |
|---|---|
| `core-mock/` | `java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z` |
| `core-connector/` | `java -jar .\target\core-connector.jar --server.port=8081 --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.core.base-url=http://127.0.0.1:1080 --connector.core.response-timeout=8s` |
| `core-adapter/` | `java -jar .\target\core-adapter.jar --server.port=8082 --adapter.connector.base-url=http://127.0.0.1:8081 --adapter.connector.response-timeout=12s` |
| `payment-store/` | `java -jar .\target\payment-store.jar --spring.datasource.url=jdbc:h2:file:../transfer-executor/target/demo/payment-store` |
| `transfer-executor/` | `java -jar .\target\transfer-executor.jar` |

La URL H2 del ejemplo guarda las órdenes de la demo en `transfer-executor/target/demo/`. Usa un UUID nuevo por escenario. Desde `transfer-executor/`, prepara la orden, ejecútala y consulta el estado persistido.

```powershell
$storeApi = 'http://127.0.0.1:8083/internal/v1/payments'
$executorApi = 'http://127.0.0.1:8084/internal/v1/payments'
$paymentId = [guid]::NewGuid().ToString()
$cid = "demo-exec-$paymentId"
$payment = "$storeApi/$paymentId"
$execution = "$executorApi/$paymentId/executions"
$body = (Resolve-Path '.\examples\requests\alta-orden.json').Path

curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "@$body"
curl.exe --include --retry 0 --max-time 45 --request POST "$execution" --header "X-Correlation-Id: $cid"
curl.exe --include --request GET "$payment" --header "X-Correlation-Id: $cid"
```

### Escenarios manuales

1. **Éxito.** Usa el arranque base con un mock nuevo. El alta devuelve `201 APPROVED`, el POST devuelve `200 EXECUTED` y el GET muestra el intento cerrado con el código `00` y su referencia. Comprueba en el mock `operacion=WS_Transferencia`, `contador=1` y la correlación del POST.
2. **Ventana nocturna.** Inicia un mock nuevo en `SUCCESS` y reinicia el conector con `--connector.demo.fixed-instant=2026-12-13T04:30:00Z`, que corresponde a las 23:30 del 12 de diciembre en Guayaquil. Con una orden nueva, el POST devuelve `503 CORE_NIGHT_WINDOW` y el GET muestra `DEFERRED` con el instante de `retryAt=2026-12-13T01:30:00-05:00`. El mock registra cero transferencias.
3. **Cupo.** Inicia un mock nuevo en `SUCCESS` y el conector con el instante hábil del arranque base y `--connector.quota.requests-per-second=1`. Consume el cupo con el GET al adaptador que aparece más abajo. Ese GET devuelve `200` y cuenta como una consulta. Ejecuta una orden nueva. El POST devuelve `429 CORE_TPS_QUOTA_EXCEEDED`, el GET del almacén muestra `DEFERRED` y el instante de `retryAt=2026-12-13T10:15:01-05:00`. El mock registra cero transferencias.
4. **Timeout ambiguo.** Recupera el conector con el instante hábil, el cupo base y `8s` de espera. Conserva `12s` en el adaptador. Inicia un mock nuevo con `--port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z`. Guarda el POST y el GET. El POST devuelve `504 CORE_RESPONSE_TIMEOUT`, `UNKNOWN`, `PENDING_RECONCILIATION` y ambos UUID. El GET devuelve la orden en `PENDING_RECONCILIATION`, versión `3`, con el mismo intento cerrado y `possibleSendAt`. Repite el POST como se muestra abajo. Este POST recibe `409 PAYMENT_NOT_RESERVABLE`; la consulta posterior conserva intento y versión. Revisa la consola de la misma instancia del mock para comprobar una sola línea `operacion=WS_Transferencia` con `contador=1` y la correlación del primer POST.

Repite la ejecución y vuelve a consultar la orden del timeout con las mismas variables.

```powershell
curl.exe --include --retry 0 --max-time 45 --request POST "$execution" --header "X-Correlation-Id: $cid-repetido"
curl.exe --include --request GET "$payment" --header "X-Correlation-Id: $cid-repetido"
```

Este GET al adaptador consume el cupo en el escenario 3. En el escenario 4, ejecútalo después de la repetición con el mismo mock y su propia correlación. La respuesta recupera la evidencia del débito simulado.

```powershell
curl.exe --include --retry 0 --max-time 20 --get 'http://127.0.0.1:8082/internal/v1/transfers' --header 'X-Correlation-Id: demo-consulta-core' --data-urlencode 'sourceAccount=00001234' --data-urlencode 'date=2026-12-13'
```

## Resultados verificados en Windows

| Comando Maven | Resultado |
|---|---|
| `dependency:tree` | Dependencias resueltas con las versiones indicadas arriba. |
| `clean compile` | `BUILD SUCCESS` con Java 25. |
| `test` | 10 unitarias, todas aprobadas. |
| `verify '-DskipUnitTests=true'` | 5 integraciones, todas aprobadas. Surefire omitido. |
| `clean package` | 10 unitarias aprobadas y JAR ejecutable generado. |
| `clean verify` | 10 unitarias y 5 integraciones aprobadas. |
| `spring-boot:run '-Dspring-boot.run.arguments=--server.port=18085'` | El servicio respondió `400 INVALID_REQUEST` a un UUID abreviado y generó una correlación. |

La cadena de cinco JAR se verificó en Windows PowerShell el 13 de diciembre de 2026. Se usaron los puertos `11080` y `18081`–`18084` porque los puertos base estaban ocupados. La demo guardó su H2, comandos, respuestas `curl.exe --include` y logs en `target/verification/`.

| Escenario | POST de ejecución | GET en payment-store | WS_Transferencia |
|---|---|---|---|
| Éxito | `200 EXECUTED` con `CORE-000001` | `EXECUTED`, versión `3` | `1` |
| Ventana | `503 CORE_NIGHT_WINDOW`, `retryAt=2026-12-13T01:30:00-05:00` | `DEFERRED`, versión `3` | `0` |
| Cupo | `429 CORE_TPS_QUOTA_EXCEEDED`, `retryAt=2026-12-13T10:15:01-05:00` | `DEFERRED`, versión `3` | `0` |
| Timeout ambiguo | `504 CORE_RESPONSE_TIMEOUT` con `UNKNOWN` | `PENDING_RECONCILIATION`, versión `3` | `1` |

En el timeout, la orden `bdf6ca34-aa8d-41b7-90b2-b37445e43a18` conservó el intento `9d8f24e4-6aa8-4976-a953-adeaff1a2d8d` con marca y cierre. El segundo POST devolvió `409 PAYMENT_NOT_RESERVABLE`. El GET posterior conservó el intento y la versión. El mock registró una sola transferencia con `contador=1`. Una consulta posterior al adaptador recuperó el débito `CORE-000001`.

El PDF del caso práctico y las copias adjuntas de los contratos citadas en el prompt no estaban disponibles en el repositorio. Su cotejo queda pendiente. La implementación se verificó con los tres OpenAPI canónicos y los JAR de la cadena local.

## Reutilizar el arquetipo

1. Define el OpenAPI de la nueva API Process y las confirmaciones concretas que debe recibir antes de cada efecto de negocio.
2. Modela las identidades, la certeza de envío y los resultados con las variantes del nuevo dominio. Verifica qué servicio posee cada transición y qué operación admite repetición.
3. Implementa y configura los puertos REST con los contratos de sus proveedores. Conserva la correlación a través de cada llamada y proyecta solo la evidencia que admite el cierre.
4. Cubre el flujo con dobles aislados y verifica la cadena desplegada con órdenes sintéticas, consulta posterior y conteos del efecto de negocio.
