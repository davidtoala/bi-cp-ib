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
| Entrada inválida · Negativo | UUID inválido, cabecera múltiple o en blanco, o presencia de cuerpo. | `400 INVALID_REQUEST` con cero llamadas salientes. [JSON](examples/executePayment/solicitud_invalida_res.json) |
| Orden inexistente · Negativo | UUID sin orden en el almacén. | `404 PAYMENT_NOT_FOUND` con `paymentId`. [JSON](examples/executePayment/orden_inexistente_res.json) |
| Orden no reservable · Negativo | La orden está en un estado que impide otra reserva o aún debe esperar `retryAt`. | `409 PAYMENT_NOT_RESERVABLE` o `PAYMENT_RETRY_NOT_DUE`. El segundo conserva `retryAt`. Ambos detienen el envío. [Orden no reservable](examples/executePayment/orden_no_reservable_res.json) · [Diferimiento vigente](examples/executePayment/orden_aun_no_elegible_res.json) |
| Marca previa o intento inactivo · Negativo | La marca devuelve `200` con el `attemptId` válido y `possibleSendAt`, o `409 PAYMENT_ATTEMPT_NOT_ACTIVE`. | `409 PAYMENT_DISPATCH_ALREADY_MARKED` o `PAYMENT_ATTEMPT_NOT_ACTIVE`, con ambos UUID y cero llamadas al adaptador. [Marca previa](examples/executePayment/marca_existente_res.json) |
| Reserva o marca sin confirmar · Negativo | Respuesta fuera de contrato, error de transporte o almacén indisponible. | `502 PAYMENT_STORE_INVALID_RESPONSE` o `503 PAYMENT_STORE_UNAVAILABLE`. Incluye `attemptId` si ya se reservó y detiene el envío. [Almacén no disponible](examples/executePayment/almacen_no_disponible_res.json) |

### CU02. Ejecutar y registrar el resultado

Los datos provienen de la reserva. Cuentas, código de banco e importe se envían como texto, y el código de banco se omite cuando está ausente. Tras la llamada monetaria, el cierre requiere `200` o `201`, el mismo intento, el resultado equivalente y el estado correspondiente. En un reintento se conserva el cuerpo, los UUID y la correlación. Al cotejar un `retryAt`, se compara el instante y se devuelve el valor original del adaptador.

| Escenario y tipo | Entrada y validación | HTTP, ejemplo y efecto observable |
|---|---|---|
| Confirmación · Positivo | Adaptador `200 EXECUTION_CONFIRMED`, código `00` y referencia opcional. | `200 EXECUTED` tras [registrar la confirmación](../payment-store/examples/recordAttemptResult/cierre_ejecutado_req.json). Una invocación monetaria. [JSON](examples/executePayment/ejecucion_confirmada_res.json) |
| Ventana o cupo · Rechazo de negocio | `503 CORE_NIGHT_WINDOW` o `429 CORE_TPS_QUOTA_EXCEEDED` con `NOT_SENT` y fecha válida. | `503` o `429`, `DEFERRED` y `retryAt`. Cero invocaciones a `WS_Transferencia`. [Ventana](examples/executePayment/ventana_nocturna_res.json) · [Cupo](examples/executePayment/cupo_agotado_res.json) |
| Operación SOAP incompatible · Rechazo definitivo | `500 INVALID_SOAP_OPERATION` con `NOT_SENT`. | `500 FAILED` tras confirmar el cierre. [Cuerpo de cierre](../payment-store/examples/recordAttemptResult/cierre_fallido_req.json) · [JSON](examples/executePayment/operacion_soap_incompatible_res.json) |
| Error general o Fault · Incierto | `500 CORE_GENERAL_ERROR` con `UNKNOWN` y código `99`, o `500 CORE_SOAP_FAULT` con `UNKNOWN`. | `500 PENDING_RECONCILIATION` tras el cierre. [Cuerpo de cierre para código 99](../payment-store/examples/recordAttemptResult/cierre_codigo_99_req.json) · [JSON](examples/executePayment/codigo_99_res.json) |
| Transporte o respuesta incompatible · Incierto | `502` contractual con `UNKNOWN`, respuesta inválida del adaptador o fallo de transporte después de la marca. | `502 PENDING_RECONCILIATION` con el motivo contractual, `CORE_ADAPTER_INVALID_RESPONSE` o `CORE_ADAPTER_TRANSPORT_ERROR`. [JSON](examples/executePayment/respuesta_core_invalida_res.json) |
| Timeout ambiguo · Incierto | `504 CORE_RESPONSE_TIMEOUT` o `CONNECTOR_RESPONSE_TIMEOUT` con `UNKNOWN`, o timeout de respuesta al esperar al adaptador. | `504 PENDING_RECONCILIATION`. Un nuevo POST recibe `409`. El timeout propio usa `CORE_ADAPTER_RESPONSE_TIMEOUT`. [Cuerpo de cierre para timeout del core](../payment-store/examples/recordAttemptResult/cierre_timeout_req.json) · [JSON](examples/executePayment/timeout_del_core_res.json) |
| Validación del adaptador · Negativo | `400 INVALID_REQUEST` contractual que precede al tramo SOAP. | `502 CORE_ADAPTER_REQUEST_REJECTED`. La orden conserva el intento marcado, consultable mediante ambos UUID. [JSON](examples/executePayment/solicitud_rechazada_adaptador_res.json) |
| Primera confirmación del cierre perdida · Recuperación | El siguiente `PUT` idempotente confirma el mismo resultado. | Devuelve el estado del cierre confirmado, como `200 EXECUTED`. Dos PUT de cierre como máximo y una llamada monetaria. [JSON](examples/executePayment/ejecucion_confirmada_res.json) |
| Cierre sin confirmar · Negativo | Rechazo definitivo o dos respuestas ambiguas al PUT. | `503 PAYMENT_RESULT_NOT_CONFIRMED` con ambos UUID. El cuerpo omite `paymentStatus` y `outcome`. [JSON](examples/executePayment/cierre_sin_confirmar_res.json) |
| Fallo propio · Negativo | Error interno al procesar una ejecución. | `500 TRANSFER_EXECUTOR_ERROR` con `paymentId` y consulta posterior en el almacén. |

Las respuestas satisfactorias usan `application/json`. Los errores usan `application/problem+json` y contienen `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId`. Los problemas asociados a un `paymentId` incluyen `instance` con la ruta de ejecución y agregan los identificadores y la evidencia que admite cada esquema. [Ejemplos y comando de referencia](examples/README.md)

El [JSON de alta](manual-tests/payment-store/alta-orden.json) prepara la orden en `payment-store` para la demo. Los ejemplos de cierre del almacén incluyen `retryAt` para [ventana](../payment-store/examples/recordAttemptResult/cierre_diferido_ventana_req.json) y [cupo](../payment-store/examples/recordAttemptResult/cierre_diferido_cupo_req.json). Los ejemplos usan datos sintéticos.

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
| `difiereOrdenPorVentanaNocturnaIT` | El adaptador simula el rechazo por ventana. Verifica `503 CORE_NIGHT_WINDOW`, `DEFERRED`, `NOT_SENT` y el mismo `retryAt` en la respuesta y el resultado guardado en memoria. |
| `difiereOrdenPorCupoAgotadoIT` | El adaptador simula el rechazo por cupo. Verifica `429 CORE_TPS_QUOTA_EXCEEDED`, `DEFERRED`, `NOT_SENT` y el mismo `retryAt` en la respuesta y el resultado guardado en memoria. |
| `registraTimeoutAmbiguoYRechazaRepeticionIT` | El primer POST devuelve `504 CORE_RESPONSE_TIMEOUT` y guarda `UNKNOWN` en memoria. El almacén rechaza la nueva reserva. El segundo POST devuelve `409 PAYMENT_NOT_RESERVABLE` y el adaptador recibe una sola llamada de transferencia. |
| `reintentaCierreSinReenviarTransferenciaIT` | Simula una confirmación perdida y un cierre idempotente confirmado. Comprueba ambos PUT con el mismo intento y cuerpo, una reserva, una marca y un envío. |

## Demostración de punta a punta

### Preparación común

Usa Windows PowerShell, Java 25 y `curl.exe`. Si necesitas generar los cinco JAR, pega este bloque desde la raíz del repositorio.

```powershell
foreach ($module in 'core-mock', 'core-connector', 'core-adapter', 'payment-store', 'transfer-executor') {
    Push-Location ".\$module"
    try {
        .\mvnw.cmd package
        if ($LASTEXITCODE -ne 0) {
            throw "Falló la compilación de $module."
        }
    } finally {
        Pop-Location
    }
}
```

Abre seis terminales de PowerShell **en la raíz del repositorio**. Para cada escenario, pega los bloques en las terminales numeradas, de la 1 a la 6. Después de cada arranque, espera `core-mock listo` o el mensaje `Started ...` del servicio antes de pasar a la siguiente terminal.

La demo usa los puertos locales `11080` y `18081` a `18084`. Al terminar cada escenario, detén los cinco procesos de la demo con `Ctrl+C`. Para ejecutar otro escenario, sigue sus seis bloques desde el inicio. Cada bloque cliente genera un UUID nuevo para la orden. Las órdenes se guardan en el H2 de la demo, bajo `transfer-executor/target/demo/manual/`.

### Escenarios manuales

#### 1. Éxito

El core simulado confirma el débito dentro del horario hábil y el ejecutor registra el resultado en la orden.

**Terminal 1 · `core-mock`**

```powershell
java -jar .\core-mock\target\core-mock.jar --port=11080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
```

**Terminal 2 · `core-connector`**

```powershell
java -jar .\core-connector\target\core-connector.jar `
    --server.port=18081 --spring.profiles.active=local `
    --connector.demo.fixed-instant=2026-12-13T15:15:00Z `
    --connector.quota.requests-per-second=10 `
    --connector.core.base-url=http://127.0.0.1:11080 --connector.core.response-timeout=8s
```

**Terminal 3 · `core-adapter`**

```powershell
java -jar .\core-adapter\target\core-adapter.jar --server.port=18082 `
    --adapter.connector.base-url=http://127.0.0.1:18081 --adapter.connector.response-timeout=12s
```

**Terminal 4 · `payment-store`**

```powershell
java -jar .\payment-store\target\payment-store.jar --server.port=18083 `
    '--spring.datasource.url=jdbc:h2:file:./transfer-executor/target/demo/manual/payment-store'
```

**Terminal 5 · `transfer-executor`**

```powershell
java -jar .\transfer-executor\target\transfer-executor.jar --server.port=18084 `
    --executor.payment-store.base-url=http://127.0.0.1:18083 `
    --executor.core-adapter.base-url=http://127.0.0.1:18082 --executor.core-adapter.response-timeout=16s
```

**Terminal 6 · Alta, ejecución y consulta**

```powershell
$paymentId = [guid]::NewGuid().ToString()
$cid = "demo-exito-$paymentId"
$payment = "http://127.0.0.1:18083/internal/v1/payments/$paymentId"
$execution = "http://127.0.0.1:18084/internal/v1/payments/$paymentId/executions"

curl.exe --silent --show-error --include --write-out '\n' --request PUT "$payment" `
    --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' `
    --data-binary '@.\transfer-executor\manual-tests\payment-store\alta-orden.json'
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 45 --request POST "$execution" `
    --header "X-Correlation-Id: $cid"
curl.exe --silent --show-error --include --write-out '\n' --request GET "$payment" --header "X-Correlation-Id: $cid"
```

**Verificación**

- El PUT devuelve `201 APPROVED` y el POST devuelve `200 EXECUTED`.
- El GET devuelve `200`, la orden `EXECUTED`, versión `3`, y el intento cerrado con `coreCode=00` y `coreReference=CORE-000001`.
- En la terminal 1 aparece una sola línea con `operacion=WS_Transferencia`, `contador=1` y la correlación del POST.

#### 2. Ventana nocturna

El instante fijo corresponde a las 23:30 del 12 de diciembre en Guayaquil. El conector bloquea el envío y la orden queda diferida hasta la reapertura.

**Terminal 1 · `core-mock`**

```powershell
java -jar .\core-mock\target\core-mock.jar --port=11080 --scenario=SUCCESS --fixed-instant=2026-12-13T04:30:00Z
```

**Terminal 2 · `core-connector`**

```powershell
java -jar .\core-connector\target\core-connector.jar `
    --server.port=18081 --spring.profiles.active=local `
    --connector.demo.fixed-instant=2026-12-13T04:30:00Z `
    --connector.quota.requests-per-second=10 `
    --connector.core.base-url=http://127.0.0.1:11080 --connector.core.response-timeout=8s
```

**Terminal 3 · `core-adapter`**

```powershell
java -jar .\core-adapter\target\core-adapter.jar --server.port=18082 `
    --adapter.connector.base-url=http://127.0.0.1:18081 --adapter.connector.response-timeout=12s
```

**Terminal 4 · `payment-store`**

```powershell
java -jar .\payment-store\target\payment-store.jar --server.port=18083 `
    '--spring.datasource.url=jdbc:h2:file:./transfer-executor/target/demo/manual/payment-store'
```

**Terminal 5 · `transfer-executor`**

```powershell
java -jar .\transfer-executor\target\transfer-executor.jar --server.port=18084 `
    --executor.payment-store.base-url=http://127.0.0.1:18083 `
    --executor.core-adapter.base-url=http://127.0.0.1:18082 --executor.core-adapter.response-timeout=16s
```

**Terminal 6 · Alta, ejecución y consulta**

```powershell
$paymentId = [guid]::NewGuid().ToString()
$cid = "demo-ventana-$paymentId"
$payment = "http://127.0.0.1:18083/internal/v1/payments/$paymentId"
$execution = "http://127.0.0.1:18084/internal/v1/payments/$paymentId/executions"

curl.exe --silent --show-error --include --write-out '\n' --request PUT "$payment" `
    --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' `
    --data-binary '@.\transfer-executor\manual-tests\payment-store\alta-orden.json'
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 45 --request POST "$execution" `
    --header "X-Correlation-Id: $cid"
curl.exe --silent --show-error --include --write-out '\n' --request GET "$payment" --header "X-Correlation-Id: $cid"
```

**Verificación**

- El PUT devuelve `201 APPROVED` y el POST devuelve `503 CORE_NIGHT_WINDOW` con `outcome=NOT_SENT`.
- El GET devuelve `200` y la orden `DEFERRED`, versión `3`. Comprueba que `retryAt` corresponde a `2026-12-13T01:30:00-05:00` en el POST y en el GET.
- En la terminal 1 quedan registradas cero invocaciones a `WS_Transferencia`.

#### 3. Cupo

El conector admite una solicitud por segundo. El GET al adaptador consume la única admisión antes del POST. El reloj fijo mantiene el cupo agotado durante toda la prueba.

**Terminal 1 · `core-mock`**

```powershell
java -jar .\core-mock\target\core-mock.jar --port=11080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
```

**Terminal 2 · `core-connector`**

```powershell
java -jar .\core-connector\target\core-connector.jar `
    --server.port=18081 --spring.profiles.active=local `
    --connector.demo.fixed-instant=2026-12-13T15:15:00Z `
    --connector.quota.requests-per-second=1 `
    --connector.core.base-url=http://127.0.0.1:11080 --connector.core.response-timeout=8s
```

**Terminal 3 · `core-adapter`**

```powershell
java -jar .\core-adapter\target\core-adapter.jar --server.port=18082 `
    --adapter.connector.base-url=http://127.0.0.1:18081 --adapter.connector.response-timeout=12s
```

**Terminal 4 · `payment-store`**

```powershell
java -jar .\payment-store\target\payment-store.jar --server.port=18083 `
    '--spring.datasource.url=jdbc:h2:file:./transfer-executor/target/demo/manual/payment-store'
```

**Terminal 5 · `transfer-executor`**

```powershell
java -jar .\transfer-executor\target\transfer-executor.jar --server.port=18084 `
    --executor.payment-store.base-url=http://127.0.0.1:18083 `
    --executor.core-adapter.base-url=http://127.0.0.1:18082 --executor.core-adapter.response-timeout=16s
```

**Terminal 6 · Alta, consumo del cupo, ejecución y consulta**

```powershell
$paymentId = [guid]::NewGuid().ToString()
$cid = "demo-cupo-$paymentId"
$payment = "http://127.0.0.1:18083/internal/v1/payments/$paymentId"
$execution = "http://127.0.0.1:18084/internal/v1/payments/$paymentId/executions"

curl.exe --silent --show-error --include --write-out '\n' --request PUT "$payment" `
    --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' `
    --data-binary '@.\transfer-executor\manual-tests\payment-store\alta-orden.json'
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 20 --get 'http://127.0.0.1:18082/internal/v1/transfers' `
    --header "X-Correlation-Id: ${cid}-consulta" --data-urlencode 'sourceAccount=00001234' --data-urlencode 'date=2026-12-13'
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 45 --request POST "$execution" `
    --header "X-Correlation-Id: $cid"
curl.exe --silent --show-error --include --write-out '\n' --request GET "$payment" --header "X-Correlation-Id: $cid"
```

**Verificación**

- El PUT devuelve `201 APPROVED`. El GET al adaptador devuelve `200` con `transfers: []` y consume el cupo.
- El POST devuelve `429 CORE_TPS_QUOTA_EXCEEDED` con `outcome=NOT_SENT`. El GET de la orden devuelve `200` y `DEFERRED`, versión `3`. En ambas respuestas, `retryAt` corresponde a `2026-12-13T10:15:01-05:00`.
- En la terminal 1 aparece una invocación a `WS_ConsultaTransferencia` y quedan registradas cero invocaciones a `WS_Transferencia`.

#### 4. Timeout ambiguo

El mock registra el débito y demora su respuesta 15 segundos. El conector agota su espera a los 8 segundos y el ejecutor registra un resultado incierto. Mantén la misma instancia del mock hasta verificar la consulta final.

**Terminal 1 · `core-mock`**

```powershell
java -jar .\core-mock\target\core-mock.jar --port=11080 --scenario=AMBIGUOUS_TIMEOUT `
    --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z
```

**Terminal 2 · `core-connector`**

```powershell
java -jar .\core-connector\target\core-connector.jar `
    --server.port=18081 --spring.profiles.active=local `
    --connector.demo.fixed-instant=2026-12-13T15:15:00Z `
    --connector.quota.requests-per-second=10 `
    --connector.core.base-url=http://127.0.0.1:11080 --connector.core.response-timeout=8s
```

**Terminal 3 · `core-adapter`**

```powershell
java -jar .\core-adapter\target\core-adapter.jar --server.port=18082 `
    --adapter.connector.base-url=http://127.0.0.1:18081 --adapter.connector.response-timeout=12s
```

**Terminal 4 · `payment-store`**

```powershell
java -jar .\payment-store\target\payment-store.jar --server.port=18083 `
    '--spring.datasource.url=jdbc:h2:file:./transfer-executor/target/demo/manual/payment-store'
```

**Terminal 5 · `transfer-executor`**

```powershell
java -jar .\transfer-executor\target\transfer-executor.jar --server.port=18084 `
    --executor.payment-store.base-url=http://127.0.0.1:18083 `
    --executor.core-adapter.base-url=http://127.0.0.1:18082 --executor.core-adapter.response-timeout=16s
```

**Terminal 6 · Alta, ejecución, repetición y consulta del débito**

```powershell
$paymentId = [guid]::NewGuid().ToString()
$cid = "demo-timeout-$paymentId"
$payment = "http://127.0.0.1:18083/internal/v1/payments/$paymentId"
$execution = "http://127.0.0.1:18084/internal/v1/payments/$paymentId/executions"

curl.exe --silent --show-error --include --write-out '\n' --request PUT "$payment" `
    --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' `
    --data-binary '@.\transfer-executor\manual-tests\payment-store\alta-orden.json'
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 45 --request POST "$execution" `
    --header "X-Correlation-Id: $cid"
curl.exe --silent --show-error --include --write-out '\n' --request GET "$payment" --header "X-Correlation-Id: $cid"
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 45 --request POST "$execution" `
    --header "X-Correlation-Id: ${cid}-repetido"
curl.exe --silent --show-error --include --write-out '\n' --request GET "$payment" --header "X-Correlation-Id: ${cid}-repetido"
curl.exe --silent --show-error --include --write-out '\n' --retry 0 --max-time 20 --get 'http://127.0.0.1:18082/internal/v1/transfers' `
    --header "X-Correlation-Id: ${cid}-consulta" --data-urlencode 'sourceAccount=00001234' --data-urlencode 'date=2026-12-13'
```

**Verificación**

- El PUT devuelve `201 APPROVED`. El primer POST devuelve `504 CORE_RESPONSE_TIMEOUT`, `outcome=UNKNOWN`, `paymentStatus=PENDING_RECONCILIATION`, `paymentId` y `attemptId`.
- El primer GET devuelve `200` con la orden `PENDING_RECONCILIATION`, versión `3`, y el mismo intento cerrado con `possibleSendAt`.
- El segundo POST devuelve `409 PAYMENT_NOT_RESERVABLE`. El GET siguiente conserva el estado, el `attemptId` y la versión.
- El GET final al adaptador devuelve `200` con un solo débito, de referencia `CORE-000001`. En la terminal 1 aparece una sola línea con `operacion=WS_Transferencia`, `contador=1` y la correlación del primer POST.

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
