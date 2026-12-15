# Implementar `transfer-executor`

Implementa `transfer-executor/` como la API Process síncrona que ejecuta una orden aprobada del arquetipo de pagos a proveedores de Banco Internacional. Trabaja desde la raíz del repositorio y limita sus cambios a `transfer-executor/`. `payment-store`, `core-adapter`, `core-connector` y `core-mock` ya están construidos.

El ejecutor reserva la orden y registra el posible envío en `payment-store`, solicita la transferencia a `core-adapter` y registra el resultado con el mismo intento. `payment-store` conserva el pago, el intento y el Outbox. El ejecutor consume REST/JSON. `core-adapter`, `core-connector` y `core-mock` componen el tramo SOAP. La conciliación y `consent-validator` quedan fuera de este arquetipo. La aprobación y la elegibilidad temporal se toman de la reserva de `payment-store`. Los contratos vigentes y este alcance prevalecen sobre las referencias anteriores a consentimiento, firmas, `BLOCKED` o conciliación automática.

## 1. Arquitectura y proyecto

- Usa **Java 25 LTS, Spring Boot 4.2.0 y Apache Maven 3.10.3 con Maven Wrapper**. Verifica las versiones efectivas y la resolución de las dependencias. Reporta los errores concretos del entorno si alguna verificación queda pendiente.
- Si el módulo ya tiene coordenadas, consérvalas. Para un módulo nuevo usa `ec.com.bancointernacional:transfer-executor:1.0-SNAPSHOT`, paquete base `ec.com.bancointernacional.transferexecutor`, clase de inicio `TransferExecutorApplication` y JAR ejecutable `target/transfer-executor.jar`. Usa Spring MVC y clientes HTTP síncronos. Mantén los timeouts explícitos y deshabilita redirecciones y reintentos de transporte en los clientes que escriben, incluida la operación monetaria. El único reintento de escritura contemplado se decide en el caso de uso al registrar el resultado.
- Aplica Clean Architecture y DDD proporcional al flujo. Mantén en `domain/` la identidad del pago y del intento, el resultado de ejecución y las reglas de certeza del envío en Java puro. En `application/` implementa la secuencia y los puertos para `payment-store` y `core-adapter`. En los adaptadores ubica DTO, mapeo JSON, Spring MVC, clientes HTTP, validación y Problem Details. Compón los clientes y su configuración fuera del dominio. La persistencia transaccional la realiza `payment-store`.
- Usa HTTP de loopback en la demo, sin autenticación ni TLS. Toma `8084` como puerto configurable del ejecutor si el módulo aún no tiene uno. Configura las URL y tiempos de ambos clientes de salida. Las escrituras de código, contratos, ejemplos y artefactos de compilación del módulo quedan en `transfer-executor/`.

```text
transfer-executor/
├── pom.xml
├── mvnw.cmd
├── .mvn/wrapper/
├── contracts/transfer-executor.openapi.yaml
├── src/main/java/ec/com/bancointernacional/transferexecutor/
│   ├── domain/
│   ├── application/
│   ├── adapters/in/web/
│   ├── adapters/out/paymentstore/
│   ├── adapters/out/coreadapter/
│   └── configuration/
├── src/main/resources/application.yml
├── src/test/java/
├── src/test/resources/fixtures/payment-store/
├── examples/
│   ├── README.md
│   └── executePayment/
├── manual-tests/payment-store/alta-orden.json
└── README.md
```

## 2. Contratos y operación

Aplica API First. El OpenAPI de `transfer-executor` define la entrada y las respuestas de esta API. Las dos dependencias directas se consumen por REST/JSON.

| Archivo del repositorio | Adjunto de referencia | Rol |
|---|---|---|
| `transfer-executor/contracts/transfer-executor.openapi.yaml` | `transfer-executor.openapi(1).yaml` | Contrato de entrada del ejecutor. Si falta, coloca la copia adjunta con su nombre canónico y conserva su contenido. |
| `payment-store/contracts/payment-store.openapi.yaml` | `payment-store.openapi(2).yaml` | Contrato consumido de reserva, marca y cierre. El alta y la consulta se usan en la demostración manual. |
| `core-adapter/contracts/core-adapter.openapi.yaml` | `core-adapter.openapi(3).yaml` | Contrato consumido del `POST /internal/v1/transfers`. |

Lee los dos contratos consumidos en sus módulos. Si un archivo canónico difiere de la copia acordada, identifica el método, el esquema o la respuesta que difiere y reporta su impacto. Los README adjuntos corresponden a `core-mock/README.md` (`README.md`), `core-connector/README.md` (`README(1).md`), `core-adapter/README.md` (`README(2).md`) y `payment-store/README.md` (`README(3).md`). Úsalos como referencia de operación local.

### Entrada y dependencias

Expón `POST /internal/v1/payments/{paymentId}/executions`. Es síncrono, recibe un UUID en la ruta y carece de cuerpo. Valida la ruta, la cabecera y la ausencia de cuerpo antes de llamar a las dependencias. Si falta `X-Correlation-Id`, genera un UUID para la secuencia. Devuelve el identificador de correlación en todas las respuestas y en el Problem Details cuando aplique. Las respuestas de éxito usan `application/json` y las de error `application/problem+json`.

| Orden | Proveedor y operación que consume el ejecutor | Entrada y confirmación exigida |
|---|---|---|
| 1 | `payment-store` · `POST /internal/v1/payments/{paymentId}/attempts` | Sin cuerpo. Exige `201` contractual, el `paymentId` solicitado, estado `PROCESSING`, un nuevo `lastAttempt.attemptId` y datos de transferencia válidos. |
| 2 | `payment-store` · `PUT /internal/v1/payments/{paymentId}/attempts/{attemptId}/dispatch-marker` | Sin cuerpo, para el intento reservado. Solo un `201` contractual del mismo intento, con `possibleSendAt`, habilita la llamada monetaria. |
| 3 | `core-adapter` · `POST /internal/v1/transfers` | JSON derivado de `transfer` de la reserva. Proyecta `sourceAccount`, `destinationAccount`, `amount`, `currency` y `destinationBankCode` cuando existe. Preserva las cuentas, el código de banco y el importe como texto. Realiza una sola llamada. |
| 4 | `payment-store` · `PUT /internal/v1/payments/{paymentId}/attempts/{attemptId}/result` | Proyecta `outcome` y solo los campos de evidencia admitidos por la variante del resultado. Un `201` de cierre o un `200` de repetición confirma el registro cuando corresponde al mismo intento y coincide con el resultado enviado. |

Usa el mismo `X-Correlation-Id` en las cuatro llamadas. Los UUID de la orden y del intento identifican datos de negocio. La cabecera identifica la secuencia de trazabilidad. La consulta posterior de una orden se realiza en `payment-store` con `GET /internal/v1/payments/{paymentId}`.

### Compuertas y cierre

- Detén el recorrido antes de llamar al adaptador si la reserva o la creación de la marca no se confirma. Traduce la orden inexistente a `404 PAYMENT_NOT_FOUND` y una reserva rechazada a `409 PAYMENT_NOT_RESERVABLE` o `PAYMENT_RETRY_NOT_DUE` según el motivo del almacén. Conserva `retryAt` para el conflicto de fecha mínima. Un `200` contractual que confirma la marca existente del mismo intento devuelve `409 PAYMENT_DISPATCH_ALREADY_MARKED`. Un intento inactivo en ese paso devuelve `409 PAYMENT_ATTEMPT_NOT_ACTIVE`. Para una respuesta incompatible del almacén usa `502 PAYMENT_STORE_INVALID_RESPONSE` y para su indisponibilidad previa al envío usa `503 PAYMENT_STORE_UNAVAILABLE`.
- Con la marca confirmada, interpreta la respuesta de `core-adapter` por su HTTP, `outcome`, `reasonCode` y evidencia compatible. Una respuesta monetaria perdida o inválida después de un posible envío se registra con `UNKNOWN` y el motivo aplicable del OpenAPI. Un `400 INVALID_REQUEST` contractual del adaptador indica un problema de entrada antes del tramo SOAP y devuelve `502 CORE_ADAPTER_REQUEST_REJECTED`. El catálogo de cierre del almacén carece de esa variante. Conserva el intento y facilita su consulta por los identificadores.
- Envía el resultado al almacén para el intento que obtuvo la marca. Si una falla es recuperable o la respuesta del cierre es ambigua, permite **una sola repetición del mismo PUT de resultado**, con el mismo `paymentId`, `attemptId`, cuerpo y correlación. Compara `retryAt` por instante al verificar un resultado equivalente. El reintento vuelve al puerto de cierre, sin repetir la reserva, la marca o la llamada monetaria. Ante rechazo definitivo del cierre o si la escritura sigue sin confirmarse, devuelve `503 PAYMENT_RESULT_NOT_CONFIRMED` con ambos UUID. El estado publicado del resultado se deriva del cierre confirmado.

| Respuesta del adaptador o evidencia del ejecutor | Datos de cierre en `payment-store` | Respuesta del ejecutor tras confirmar el cierre |
|---|---|---|
| `200 EXECUTION_CONFIRMED` con `coreCode="00"` | `EXECUTION_CONFIRMED`, código y referencia si existe. | `200` con `EXECUTED`, `paymentId`, `attemptId` y evidencia de la confirmación. |
| `429 NOT_SENT CORE_TPS_QUOTA_EXCEEDED` o `503 NOT_SENT CORE_NIGHT_WINDOW` | `NOT_SENT`, motivo y `retryAt` original. | `429` o `503`, respectivamente, con `DEFERRED` y `retryAt`. |
| `500 NOT_SENT INVALID_SOAP_OPERATION` | `NOT_SENT` e `INVALID_SOAP_OPERATION`. | `500` con `FAILED` y el mismo motivo. |
| `500 UNKNOWN CORE_GENERAL_ERROR` con `coreCode="99"` o `CORE_SOAP_FAULT` | `UNKNOWN`, motivo y código `99` cuando corresponde. | `500` con `PENDING_RECONCILIATION`. |
| `502` incierto del adaptador o respuesta inválida o transporte incierto hacia él | `UNKNOWN` con el motivo del contrato, incluido `CORE_ADAPTER_INVALID_RESPONSE` o `CORE_ADAPTER_TRANSPORT_ERROR` cuando corresponda. | `502` con `PENDING_RECONCILIATION`. |
| `504` incierto del adaptador o vence la espera del ejecutor hacia el adaptador tras un posible envío | `UNKNOWN` con `CORE_RESPONSE_TIMEOUT`, `CONNECTOR_RESPONSE_TIMEOUT` o `CORE_ADAPTER_RESPONSE_TIMEOUT`, según el punto donde venció la espera. | `504` con `PENDING_RECONCILIATION`. |

Incluye en el README los Problem Details de `400`, `404`, `409`, `429`, `500`, `502`, `503` y `504` pertinentes. Usa `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId` según el contrato. Incluye `instance` cuando aplique y `paymentId`, `attemptId`, `paymentStatus`, `outcome`, `coreCode` y `retryAt` conforme al esquema de cada motivo. En el `503 PAYMENT_RESULT_NOT_CONFIRMED` devuelve los identificadores sin inferir el estado de la orden. Para un fallo interno propio usa `500 TRANSFER_EXECUTOR_ERROR`.

## 3. Casos de uso y escenarios

Documenta cada caso en el README con su descripción, escenarios positivos y negativos, datos de entrada, validaciones, estado HTTP, ejemplo JSON y efecto observable. El contrato de entrada carece de cuerpo. Los JSON de preparación pertenecen al alta de la orden en `payment-store`.

### CU01. Iniciar una ejecución

Valida la solicitud, reserva la orden y registra la marca previa al posible envío. En cada ejemplo usa un `paymentId` UUID y `X-Correlation-Id`.

| Escenario y tipo | Datos de entrada | Comportamiento y validaciones | Datos de salida y evidencia |
|---|---|---|---|
| Solicitud inválida · Negativo | UUID inválido o `POST` con cuerpo. | Rechaza antes de pedir reserva. | `400 INVALID_REQUEST` y cero llamadas salientes. |
| Orden inexistente o no reservable · Negativo | UUID sin orden o con estado que impide reservar. | Respeta el rechazo de `payment-store`. Conserva `retryAt` si el diferimiento sigue vigente. | `404 PAYMENT_NOT_FOUND` o `409` con el motivo contractual y cero llamadas monetarias. |
| Marca ya existente · Negativo | Reserva `201` y marca `200` para ese intento. | Interpreta el `200` como evidencia de una marca previa. | `409 PAYMENT_DISPATCH_ALREADY_MARKED`, con ambos UUID y cero llamadas al adaptador. |
| Reserva o marca incierta · Negativo | Error de transporte o respuesta incompatible antes del envío. | Exige confirmación semántica del intento y de la nueva marca. | `503 PAYMENT_STORE_UNAVAILABLE` o `502 PAYMENT_STORE_INVALID_RESPONSE`, según la causa, y cero llamadas al adaptador. |

### CU02. Ejecutar y registrar el resultado

Inicia desde una reserva confirmada y una marca creada. Usa los datos del intento para el cierre. Los escenarios del core corresponden a los README adjuntos y las respuestas de esta API a su OpenAPI.

| Escenario y tipo | Datos de entrada | Comportamiento y validaciones | Datos de salida y evidencia |
|---|---|---|---|
| Ejecución confirmada · Positivo | Adaptador con `200 EXECUTION_CONFIRMED` y código `00`. | Guarda la evidencia y confirma el cierre en el almacén. | `200 EXECUTED` y consulta `EXECUTED`. Una invocación monetaria. |
| Ventana nocturna o cupo · Negativo de negocio | `CORE_NIGHT_WINDOW` o `CORE_TPS_QUOTA_EXCEEDED` con `NOT_SENT` y fecha válida. | Conserva el motivo y el `retryAt` en el resultado persistido. | `503` o `429` con `DEFERRED` y cero invocaciones SOAP a `WS_Transferencia`. |
| Rechazo SOAP definitivo · Negativo de negocio | `500 INVALID_SOAP_OPERATION` con `NOT_SENT`. | Registra el rechazo previo al envío y confirma el cierre. | `500` con `FAILED` y el resultado confirmado. |
| Timeout ambiguo · Negativo de negocio | `504 CORE_RESPONSE_TIMEOUT` con `UNKNOWN`. El mock ya registró el débito. | Registra `UNKNOWN` y verifica la consulta de la orden. | `504`, orden `PENDING_RECONCILIATION` y una invocación monetaria. Un segundo `POST` de ejecución recibe `409`. |
| Código general `99` · Negativo de negocio | `500 CORE_GENERAL_ERROR`, `UNKNOWN` y código `99`. | Conserva el código como evidencia incierta del intento. | `500` con `PENDING_RECONCILIATION`, consultable y sin nueva reserva. |
| Pérdida de confirmación del cierre · Positivo de recuperación | Primera escritura del resultado sin confirmación y segunda con `200` o `201` válido. | Repite solo el cierre idempotente con el mismo cuerpo y UUID. | Estado confirmado según el resultado, dos escrituras como máximo y una llamada monetaria. |
| Cierre sin confirmar · Negativo | Falla definitiva del registro o segunda respuesta todavía incierta. | Conserva el identificador del intento y termina el flujo. | `503 PAYMENT_RESULT_NOT_CONFIRMED`, con `paymentId` y `attemptId` y una llamada monetaria. |

### Datos de ejemplo

Crea `manual-tests/payment-store/alta-orden.json` para las pruebas manuales, compatible con el alta de `payment-store`. Genera un UUID de orden por escenario. En los ejemplos del README, toma el `attemptId` de la reserva o del resultado, según el paso.

```json
{
  "sourceAccount": "00001234",
  "destinationAccount": "00102030",
  "destinationBankCode": "002",
  "amount": "125.50",
  "currency": "USD"
}
```

Usa como cuerpos de ejemplo para el puerto de registro de resultado los siguientes JSON. Conserva los nombres de campos de los dos OpenAPI consumidos.

| Evidencia | Cuerpo enviado a `payment-store` |
|---|---|
| Confirmación | `{"outcome":"EXECUTION_CONFIRMED","coreCode":"00","coreReference":"CORE-000001"}` |
| Ventana | `{"outcome":"NOT_SENT","reasonCode":"CORE_NIGHT_WINDOW","retryAt":"2026-12-13T01:30:00-05:00"}` |
| Cupo | `{"outcome":"NOT_SENT","reasonCode":"CORE_TPS_QUOTA_EXCEEDED","retryAt":"2026-12-13T10:15:01-05:00"}` |
| Timeout | `{"outcome":"UNKNOWN","reasonCode":"CORE_RESPONSE_TIMEOUT"}` |
| Código `99` | `{"outcome":"UNKNOWN","reasonCode":"CORE_GENERAL_ERROR","coreCode":"99"}` |

Guarda los cuerpos de respuesta del ejecutor en `examples/executePayment/` con el nombre `<escenario>_res.json`. Incluye confirmación, orden no reservable, marca existente, diferimiento, timeout y cierre sin confirmar. Usa cuentas y referencias sintéticas e incluye `instance` cuando el error se asocia a un `paymentId`. Documenta el POST sin cuerpo con `curl` en `examples/README.md`. Las pruebas de integración leen las mismas respuestas. Los cuerpos de cierre usados solo por las pruebas de aplicación se guardan en `src/test/resources/fixtures/payment-store/`.

## 4. Requerimientos no funcionales

| Nombre | Descripción | Cómo se implementa y se verifica |
|---|---|---|
| Prevención de doble débito | Una ejecución monetaria como máximo por intento. | Reserva transaccional del almacén, marca `201`, un envío por el cliente HTTP y reintento acotado al cierre. Verifica conteos de los puertos y el contador del mock. |
| Consistencia del estado consultado | El estado comunicado corresponde al resultado confirmado por el almacén. | Valida la respuesta del PUT de cierre. Usa el GET de `payment-store` para verificar el resultado, el intento y la versión. La transacción de cierre y Outbox pertenece al almacén. |
| Resultado incierto | Un timeout posterior a posible envío queda observable y fuera de una nueva reserva. | Persiste `UNKNOWN` con su motivo, devuelve `PENDING_RECONCILIATION` tras confirmar el cierre y verifica `409` en una nueva ejecución. |
| Trazabilidad y registros | La secuencia se puede seguir con una correlación común. | Propaga y devuelve `X-Correlation-Id`. Registra operación, duración, motivo y estado de forma estructurada, sin cuentas, datos personales, credenciales ni cuerpos JSON/SOAP. Limpia el contexto al terminar la solicitud. |
| Presupuesto de espera | El ejecutor da margen al adaptador para reportar su resultado y al almacén para confirmarlo. | Configura timeouts por cliente. En la demo usa 8 s en el conector, 12 s en el adaptador, 16 s de espera hacia el adaptador y 15 s de demora en el mock. El cliente de prueba concede margen a la secuencia completa. |
| Reutilización | Otro tren puede reproducir la API y sus garantías desde el repositorio. | Conserva el OpenAPI, ejemplos, dobles y comandos verificables en el README, con las responsabilidades de cada módulo. |

## 5. Pruebas unitarias automáticas

Implementa los casos de mayor valor con JUnit y dobles en los puertos. Máximo **10 casos unitarios efectivos**, incluidas las variantes parametrizadas.

| Prueba | Escenario | Arrange | Act | Assert |
|---|---|---|---|---|
| `detieneEjecucionCuandoLaReservaEsRechazada` | Reserva no elegible. | Puerto de almacén devuelve `409`. | Ejecuta la orden. | Propaga el motivo, cero marcas y cero llamadas monetarias. |
| `detieneEjecucionConMarcaExistente` | La marca devuelve `200`. | Reserva válida y marca original. | Ejecuta la orden. | `PAYMENT_DISPATCH_ALREADY_MARKED`, cero llamadas monetarias y cero cierres. |
| `detieneEjecucionConMarcaIncierta` | No se confirma la marca. | Reserva válida y timeout en la marca. | Ejecuta la orden. | Error de dependencia, cero llamadas monetarias y una solicitud de marca. |
| `proyectaDatosDeTransferenciaDesdeLaReserva` | Proyección contractual REST. | Cuentas con ceros iniciales, importe de texto y banco destino opcional ausente. | Construye el envío. | Conserva texto y moneda, omite el banco opcional y usa los datos de la reserva. |
| `difiereRechazoTemporalProbado` | Ventana y cupo, dos variantes efectivas. | `NOT_SENT`, motivo correspondiente y `retryAt` válido. | Proyecta el cierre. | Solicita `DEFERRED` con el mismo motivo y fecha mínima. |
| `registraRechazoSOAPDefinitivo` | `INVALID_SOAP_OPERATION` con `NOT_SENT`. | Problem Details contractual `500`. | Proyecta el cierre. | `NOT_SENT` sin `retryAt` y respuesta `FAILED` al confirmar el cierre. |
| `conservaCodigo99ComoIncierto` | Código `99` del core. | `500 CORE_GENERAL_ERROR` y `UNKNOWN` con código `99`. | Proyecta el cierre. | Mantiene motivo y código. Tras el cierre devuelve `PENDING_RECONCILIATION`. |
| `clasificaTimeoutLocalDelAdaptador` | Vence el cliente del ejecutor esperando al adaptador. | Reserva y marca válidas, una llamada con timeout. | Ejecuta la orden. | Solicita `UNKNOWN CORE_ADAPTER_RESPONSE_TIMEOUT`, sin segundo envío. |
| `conservaIntentoAnteRechazoDeEntradaDelAdaptador` | `400 INVALID_REQUEST` contractual del adaptador. | Reserva y marca válidas, respuesta de validación del adaptador. | Ejecuta la orden. | Devuelve `502 CORE_ADAPTER_REQUEST_REJECTED` con los UUID y conserva el intento sin un cierre incompatible. |

## 6. Pruebas de integración automáticas con dobles

Implementa como máximo **5 casos de integración efectivos** con `MockMvc` en el mismo proceso. Integra el controlador, el manejo de errores, el caso de uso y los mapeadores. Sustituye los puertos de `payment-store` y `core-adapter` por dobles en memoria. Ejecuta las suites sin abrir puertos, sin base de datos y sin levantar MockServer. Los conteos de estos tests verifican interacciones simuladas. El recorrido manual confirma el comportamiento de los módulos levantados.

| Prueba | Escenario | Arrange | Mock que implementa | Act | Assert |
|---|---|---|---|---|---|
| `ejecutaOrdenHastaCierreConfirmadoIT` | Recorrido completo y correlación. | UUID válido y cabecera conocida. | Almacén con reserva, marca y cierre `201`, adaptador con confirmación `00`. | `POST` de ejecución. | `200 EXECUTED`, referencia, orden de las cuatro llamadas, una llamada monetaria y misma correlación. |
| `rechazaSolicitudConCuerpoIT` | Entrada fuera del OpenAPI. | UUID válido y cuerpo JSON. | Ambos puertos registran sus interacciones. | `POST` con cuerpo. | `400`, Problem Details, cabecera de correlación y cero llamadas a ambos puertos. |
| `exponeTimeoutTrasGuardarResultadoInciertoIT` | Timeout reportado por el core. | Reserva y marca nuevas. | Adaptador devuelve `504 CORE_RESPONSE_TIMEOUT` y almacén confirma `UNKNOWN`. | `POST` de ejecución. | `504`, `PENDING_RECONCILIATION`, ambos UUID y una llamada al adaptador. |
| `reintentaCierreSinReenviarTransferenciaIT` | Cierre registrado pero su primera confirmación se pierde. | Orden reservada y marcada. | Adaptador confirma ejecución. Almacén simula timeout y devuelve `200` con el cierre original al repetir. | `POST` de ejecución. | `200 EXECUTED`, mismo UUID de intento y cuerpo en ambos PUT de cierre, una sola reserva, una sola marca y una sola llamada monetaria. |
| `devuelve503CuandoElCierreSigueInciertoIT` | Dos respuestas de cierre sin confirmación. | Orden reservada y marcada. | Adaptador devuelve resultado válido y almacén simula dos timeouts de cierre. | `POST` de ejecución. | `503 PAYMENT_RESULT_NOT_CONFIRMED` con ambos UUID, dos PUT de cierre y una sola invocación monetaria. El cuerpo omite un estado de pago sin confirmar. |

## 7. README y demostración en Windows PowerShell

Entrega `README.md` con arquitectura, responsabilidades, casos de uso, requerimientos no funcionales, tablas de pruebas, ejemplos y los pasos para reutilizar el arquetipo en otra API. Incluye una tabla con propiedad, propósito, formato, valor efectivo y forma de configurarla. Usa estos valores como convenciones de la demo si no hay configuración vigente del ejecutor.

| Parámetro | Predeterminado | Formato o propósito |
|---|---|---|
| `server.address` | `127.0.0.1` | Loopback HTTP. |
| `server.port` | `8084` | Puerto local del ejecutor. |
| `executor.payment-store.base-url` | `http://127.0.0.1:8083` | Origen REST de `payment-store`. |
| `executor.payment-store.connect-timeout` y `executor.payment-store.response-timeout` | `1s` y `3s` | Duraciones positivas por llamada al almacén. |
| `executor.core-adapter.base-url` | `http://127.0.0.1:8082` | Origen REST de `core-adapter`. |
| `executor.core-adapter.connect-timeout` y `executor.core-adapter.response-timeout` | `1s` y `16s` | Duraciones positivas. La de respuesta supera los `12s` del adaptador. |

Configura Surefire para `*Test` y Failsafe para `*IT`. Aplica `skipUnitTests=false` por defecto y vincúlalo solo al `skipTests` de Surefire. Documenta estos comandos desde `transfer-executor/` con las rutas y versiones verificadas.

```powershell
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd clean compile
.\mvnw.cmd test
.\mvnw.cmd verify '-DskipUnitTests=true'
.\mvnw.cmd clean verify
.\mvnw.cmd clean package
.\mvnw.cmd spring-boot:run
java -jar .\target\transfer-executor.jar
```

### Arranque base

Usa los JAR existentes y una terminal por módulo, con cada comando ejecutado desde la carpeta indicada. Espera los mensajes de disponibilidad o comprueba los puertos con `Test-NetConnection`. Detén los procesos con `Ctrl+C`. Ajusta las URL consumidoras si cambias un puerto.

| Carpeta | Comando PowerShell |
|---|---|
| `core-mock/` | `java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z` |
| `core-connector/` | `java -jar .\target\core-connector.jar --server.port=8081 --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z --connector.core.base-url=http://127.0.0.1:1080 --connector.core.response-timeout=8s` |
| `core-adapter/` | `java -jar .\target\core-adapter.jar --server.port=8082 --adapter.connector.base-url=http://127.0.0.1:8081 --adapter.connector.response-timeout=12s` |
| `payment-store/` | `java -jar .\target\payment-store.jar`. La demo usa `8083` y la H2 en archivo del módulo. |
| `transfer-executor/` | `java -jar .\target\transfer-executor.jar` con las URL y tiempos documentados. |

### Preparar, ejecutar y consultar una orden

Repite este bloque en `transfer-executor/` con un UUID nuevo para cada escenario. Usa un valor de correlación distintivo para el escenario. Documenta los comandos completos con `curl.exe --include`. El alta usa `--data-binary` y el POST de ejecución carece de cuerpo.

```powershell
$storeApi = 'http://127.0.0.1:8083/internal/v1/payments'
$executorApi = 'http://127.0.0.1:8084/internal/v1/payments'
$paymentId = [guid]::NewGuid().ToString()
$cid = "demo-exec-$paymentId"
$payment = "$storeApi/$paymentId"
$execution = "$executorApi/$paymentId/executions"
$body = (Resolve-Path '.\manual-tests\payment-store\alta-orden.json').Path

curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "@$body"
curl.exe --include --retry 0 --max-time 45 --request POST "$execution" --header "X-Correlation-Id: $cid"
curl.exe --include --request GET "$payment" --header "X-Correlation-Id: $cid"
```

### Escenarios manuales de punta a punta

1. **Ejecución exitosa.** Usa el arranque base con una instancia nueva del mock en `SUCCESS`. El alta devuelve `201 APPROVED`. La ejecución devuelve `200 EXECUTED`. El GET muestra un intento cerrado con `EXECUTION_CONFIRMED` y su referencia cuando existe. Verifica `operacion=WS_Transferencia`, `contador=1` y la misma correlación en el mock.
2. **Ventana nocturna.** Inicia el mock en `SUCCESS` con contadores en cero. Conserva el comando del conector y cambia `--connector.demo.fixed-instant` a `2026-12-13T04:30:00Z`, que representa las 23:30 del 12 de diciembre en Guayaquil. Ejecuta sobre una orden nueva. Espera `503 CORE_NIGHT_WINDOW`, `DEFERRED` y `retryAt=2026-12-13T01:30:00-05:00`. El GET conserva el mismo instante mínimo y el mock registra cero transferencias.
3. **Cupo agotado.** Usa un mock nuevo en `SUCCESS` y el conector con el instante hábil del arranque base y `--connector.quota.requests-per-second=1`. Consume el único cupo con el GET del adaptador que se muestra abajo antes de ejecutar la orden nueva. La consulta inicial devuelve `200`. La ejecución devuelve `429 CORE_TPS_QUOTA_EXCEEDED` con `DEFERRED` y `retryAt=2026-12-13T10:15:01-05:00`. El mock registra una consulta y cero transferencias.
4. **Timeout ambiguo.** Recupera el arranque hábil del conector con espera de 8 s y cupo base. Conserva los 12 s del adaptador. Inicia una instancia nueva del mock en `AMBIGUOUS_TIMEOUT` con `--delay-ms=15000` y `--fixed-instant=2026-12-13T15:15:00Z`. Ejecuta sobre una orden nueva. El POST debe responder `504 CORE_RESPONSE_TIMEOUT`, `UNKNOWN` y `PENDING_RECONCILIATION`, con `paymentId` y `attemptId`. Guarda la respuesta y el GET de `payment-store`. El GET debe mostrar `PENDING_RECONCILIATION`, versión `3` y el mismo intento cerrado con marca de posible envío. Repite el POST sobre el mismo pago y verifica `409 PAYMENT_NOT_RESERVABLE`. El GET posterior conserva el intento y la versión. La consola de la misma instancia del mock muestra una única invocación a `WS_Transferencia` con la correlación del primer POST y `contador=1` también después del segundo POST.

Para consumir el cupo del escenario 3 usa este comando. En el escenario 4, el mismo GET, ejecutado **después** de las comprobaciones y con su propia correlación, permite recuperar la evidencia del débito simulado. Conserva la instancia del mock para esa consulta. El GET del adaptador es una comprobación manual; el estado de la orden se consulta en `payment-store`.

```powershell
curl.exe --include --retry 0 --max-time 20 --get 'http://127.0.0.1:8082/internal/v1/transfers' --header 'X-Correlation-Id: demo-consulta-core' --data-urlencode 'sourceAccount=00001234' --data-urlencode 'date=2026-12-13'
```

Para repetir el POST del timeout y volver a consultar la orden, conserva las variables del bloque de preparación.

```powershell
curl.exe --include --retry 0 --max-time 45 --request POST "$execution" --header "X-Correlation-Id: $cid-repetido"
curl.exe --include --request GET "$payment" --header "X-Correlation-Id: $cid-repetido"
```

## 8. Entregables y criterios de aceptación

- Entrega el código de `transfer-executor/`, configuración, POM, Maven Wrapper, JAR ejecutable, pruebas, ejemplos y README. Conserva los contratos canónicos y registra cualquier incompatibilidad concreta encontrada.
- Comprueba que la API atienda el POST acordado y devuelva las respuestas del OpenAPI. Usa Problem Details y la misma correlación de entrada a salida. Las respuestas con estado de pago derivado del resultado requieren el cierre confirmado.
- Verifica que la reserva y la primera marca sean las compuertas efectivas del envío. Las pruebas de cierre deben comprobar una sola llamada monetaria, un máximo de dos PUT idempotentes de resultado y el `503` acordado si la confirmación sigue incierta.
- Ejecuta las suites separadas y juntas dentro de sus límites y con dobles en memoria. Verifica el arranque del JAR y, con los módulos disponibles, documenta el resultado real de los recorridos de éxito, rechazo previo y timeout ambiguo. En este último incluye el `504`, la orden consultable, el `409` de la segunda ejecución y el contador monetario en uno.
- Reporta comandos ejecutados, resultados de compilación y pruebas, cantidad de casos, ruta del JAR y evidencia observada en los recorridos manuales. Identifica el impedimento concreto de cualquier validación que quede pendiente.
