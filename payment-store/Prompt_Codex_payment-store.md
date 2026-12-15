# Implementar `payment-store`

Implementa `payment-store/` como la API System que persiste las órdenes del arquetipo de pagos a proveedores de Banco Internacional. Trabaja desde la raíz del repositorio y limita las escrituras a `payment-store/`. `core-mock`, `core-connector` y `core-adapter` ya están construidos. `transfer-executor` consume esta API para reservar la orden, registrar la marca de posible envío y reportar el resultado que obtiene del adaptador. En la demo, `curl.exe` puede ejercer ese rol directamente.

El alcance de este módulo es REST/JSON y persistencia local en H2. La conciliación y `consent-validator` quedan fuera del arquetipo implementado. `PENDING_RECONCILIATION` representa un resultado incierto disponible para consulta por `paymentId` y excluido de nuevas reservas. El alcance del Outbox termina en guardar el evento.

## 1. Arquitectura y proyecto

- Usa **Java 25 LTS, Spring Boot 4.2.0 y Apache Maven 3.10.3 con Maven Wrapper**, además de Spring MVC, Spring JDBC y H2. Comprueba las versiones efectivas y la resolución de dependencias. Si el entorno bloquea alguna de ellas, reporta la coordenada o distribución y el error concreto, y completa las comprobaciones independientes que sí estén disponibles.
- Si el módulo ya tiene coordenadas, consérvalas. Para un módulo nuevo usa `ec.com.bancointernacional:payment-store:1.0-SNAPSHOT`, paquete base `ec.com.bancointernacional.paymentstore`, clase de inicio `PaymentStoreApplication` y JAR ejecutable `target/payment-store.jar`. Compila con el POM del módulo.
- Aplica Clean Architecture y DDD. Modela la orden, el intento, los estados y las reglas de transición en Java puro. Implementa los casos de uso y puertos en aplicación, el contrato HTTP y sus DTO en el adaptador de entrada, y el SQL y las transacciones en el adaptador de salida. Usa transacciones cortas para las operaciones que escriben. Los controladores se limitan a validar, mapear y delegar.
- Levanta la demo en HTTP sobre `127.0.0.1`, sin autenticación ni TLS. Usa el puerto configurado en el módulo o `8083` como convención local configurable. El servicio levanta su propia H2 embebida en archivo.

```text
payment-store/
├── pom.xml
├── mvnw.cmd
├── .mvn/wrapper/
├── contracts/payment-store.openapi.yaml
├── src/main/java/ec/com/bancointernacional/paymentstore/
│   ├── domain/
│   ├── application/
│   ├── adapters/in/web/
│   ├── adapters/out/persistence/
│   └── configuration/
├── src/main/resources/
│   ├── application.yml
│   └── schema.sql
├── src/test/java/
├── examples/
│   ├── registerPayment/
│   ├── getPayment/
│   ├── reservePayment/
│   ├── markPossibleDispatch/
│   └── recordAttemptResult/
└── README.md
```

## 2. Contratos y configuración

Aplica API First. Usa `contracts/payment-store.openapi.yaml` como fuente de verdad de esta API y `src/main/resources/schema.sql` como fuente del esquema H2. Si faltan, instala en esas rutas las copias de `payment-store.openapi(1).yaml` y `schema(1).sql` sin alterar su contenido. Conserva las copias canónicas que ya coincidan. Si difieren, identifica el archivo y la diferencia concreta antes de proponer ajustes. Usa `core-adapter/contracts/core-adapter.openapi.yaml` o el adjunto `core-adapter.openapi(2).yaml` como referencia de los resultados de transferencia, en modo lectura.

Usa la base `/internal/v1/payments`. En las rutas, `paymentId` y `attemptId` son UUID. Todas las respuestas del contrato devuelven `X-Correlation-Id`. Las operaciones con cuerpo reciben `application/json`.

| Operación | Entrada | Respuesta exitosa |
|---|---|---|
| `PUT /internal/v1/payments/{paymentId}` | UUID asignado por el llamador y datos de transferencia. | `201` con `Location` y la orden `APPROVED`. `200` con la orden vigente ante una repetición equivalente. |
| `GET /internal/v1/payments/{paymentId}` | UUID de la orden. | `200` con el estado vigente, los datos de transferencia y `lastAttempt` cuando existe. |
| `POST /internal/v1/payments/{paymentId}/attempts` | UUID de la orden. Operación sin cuerpo. | `201` con `Location`, la orden `PROCESSING` y el `attemptId` generado en `lastAttempt`. |
| `PUT /internal/v1/payments/{paymentId}/attempts/{attemptId}/dispatch-marker` | UUID de la orden y del intento. Operación sin cuerpo. | `201` con el intento y `possibleSendAt` al crear la marca. `200` con la marca original al repetirla. |
| `PUT /internal/v1/payments/{paymentId}/attempts/{attemptId}/result` | UUID de la orden y del intento, más el resultado proyectado por el ejecutor. | `201` con el intento cerrado, el resultado y `resultingStatus`. `200` con el resultado persistido en una repetición equivalente. |

Implementa las restricciones del YAML, incluidos campos requeridos y condicionales. El alta acepta `sourceAccount`, `destinationAccount`, `amount`, `currency` y `destinationBankCode` opcional. Conserva los ceros a la izquierda y el valor textual de las cuentas y el código de banco. Acepta `amount` como texto decimal positivo acorde con `DECIMAL(19,2)` y compáralo por valor con `BigDecimal`. Usa `USD`. El estado inicial `APPROVED` lo asigna esta API. La versión de estado empieza en `1` y aumenta con cada transición de la orden.

Para H2 usa `jdbc:h2:file:./data/payment-store` como URL local configurable desde `payment-store/`, usuario local `sa` y contraseña vacía por defecto en la demo. Configura `spring.sql.init.mode=always` para ejecutar el `schema.sql` original. Conserva `payment_order`, `payment_attempt` y `outbox_event` entre arranques. Usa `TIMESTAMP WITH TIME ZONE` tal como lo define el DDL. Compara `retryAt` por instante e inyecta un `Clock` para poder probar los límites sin esperar. Inicia el servicio sin sembrar órdenes ajenas a las pruebas. Los ejemplos de alta preparan los datos que necesita la demo.

## 3. Casos de uso y escenarios

Usa datos sintéticos. En el README, desarrolla cada escenario con su nombre y descripción, tipo positivo o negativo, estado inicial, método y ruta, cabeceras, cuerpo o indicación de que no aplica, pasos, validaciones, respuesta HTTP, ejemplo JSON y efecto en la persistencia. Las fichas siguientes fijan los casos que se deben documentar.

### CU01. Registrar una orden aprobada

Registra una orden con un `paymentId` estable asignado por el llamador. El primer registro crea una fila con estado `APPROVED` y versión `1`. Para una clave existente, compara los datos inmutables de transferencia. Usa la clave primaria de H2 para proteger el alta concurrente y resuelve una colisión con una lectura y comparación de la orden confirmada.

| Escenario | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|
| Registrar una orden nueva · Positivo | `PUT` con UUID nuevo, `X-Correlation-Id` y `alta_orden_req.json`. | Inserta la orden aprobada, con cuentas como texto y sin intento. | `201`, `Location`, estado `APPROVED`, versión `1`. |
| Repetir el alta · Positivo | Mismo UUID y mismos datos. Ejemplo de importe equivalente `"125.5"` frente a `"125.50"`. | Recupera la orden vigente y conserva su historial. | `200` con la orden existente. |
| Reutilizar el ID con otro importe · Negativo | Mismo UUID y `alta_orden_conflicto_req.json` con importe `"126.50"`. | Detecta datos distintos y conserva la fila original. | `409 PAYMENT_DATA_CONFLICT`. |
| Registrar datos inválidos · Negativo | Importe `"0.00"`, otro campo inválido o UUID mal formado. | Rechaza en el límite HTTP y conserva la persistencia sin cambios. | `400 INVALID_REQUEST`. |

### CU02. Consultar la orden y su último intento

Recupera por `paymentId` la orden y el intento con mayor `attemptNumber`. Muestra `possibleSendAt` y el resultado cuando existan.

| Escenario | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|
| Consultar una orden incierta · Positivo | `GET` de una orden cuyo último intento cerró con `UNKNOWN`. | Recupera la evidencia persistida del intento y el estado de la orden. | `200`, `PENDING_RECONCILIATION` y el resultado incierto en `lastAttempt`. |
| Consultar una orden inexistente · Negativo | `GET` con UUID válido sin fila asociada. | Busca por ID y aplica el error del contrato. | `404 PAYMENT_NOT_FOUND`. |

### CU03. Reservar la orden y crear el intento

Ejecuta una sola transacción H2. Usa un `UPDATE` por `paymentId` que cambie la orden a `PROCESSING`, limpie `retryAt` e incremente la versión, con la condición `payment_status = 'APPROVED' OR (payment_status = 'DEFERRED' AND retry_at <= :now)`. Si afecta una fila, asigna el siguiente `attemptNumber` e inserta el intento con UUID, instante y correlación. Confirma la transacción antes de devolver la reserva. Si la inserción falla, revierte el cambio de estado. Al no obtener la reserva, distingue orden inexistente, diferimiento aún vigente y estado no elegible.

| Escenario | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|
| Reservar aprobada o diferida habilitada · Positivo | `POST` sin cuerpo sobre `APPROVED` o `DEFERRED` con `retryAt <= now`. | Cambia de estado y crea el intento en la misma transacción. | `201`, `Location`, orden `PROCESSING` y `lastAttempt.attemptId`. |
| Dos reservas simultáneas · Negativo para la perdedora | Dos `POST` concurrentes para el mismo UUID inicialmente aprobado. | Solo una actualización condicional crea un intento. | Un `201` y un `409 PAYMENT_NOT_RESERVABLE`. H2 contiene un intento para la orden. |
| Reservar antes de retryAt · Negativo | Orden `DEFERRED` con fecha mínima futura. | Conserva estado, versión e intentos. | `409 PAYMENT_RETRY_NOT_DUE` con `retryAt`. |
| Reservar una orden con posible débito · Negativo | Orden `PENDING_RECONCILIATION`. | La orden queda fuera de la condición de reserva. | `409 PAYMENT_NOT_RESERVABLE` y el intento anterior sigue siendo el último. |

### CU04. Registrar la marca de posible envío

Valida que el intento pertenezca al `paymentId`. Para crear la marca, el intento debe estar activo y la orden en `PROCESSING`. Serializa la escritura con el mismo bloqueo de la fila de la orden que usa el cierre. Persiste `possibleSendAt` de forma atómica y consérvalo en las repeticiones. Solo el `201` de creación de la marca permite al ejecutor continuar con el envío previsto.

| Escenario | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|
| Marcar el intento activo · Positivo | `PUT` sin cuerpo sobre el intento recién reservado. | Guarda el primer instante de posible envío. | `201` con `possibleSendAt`. |
| Repetir la marca · Positivo | Mismos UUID con marca ya persistida, incluso si el intento cerró. | Recupera la marca original sin otra escritura. | `200` con el mismo `possibleSendAt`. |
| Usar un intento de otra orden · Negativo | `attemptId` que no pertenece al `paymentId` indicado. | Valida el par de identificadores antes de actuar. | `404 PAYMENT_ATTEMPT_NOT_FOUND`. |

### CU05. Registrar el resultado, cambiar el estado y escribir Outbox

Recibe del ejecutor los campos de resultado admitidos por el OpenAPI de `payment-store`. El código HTTP original de `core-adapter` informa el resultado de la llamada monetaria. El código HTTP de esta API informa el resultado de la escritura del intento.

Serializa las escrituras del mismo pago con un bloqueo de la fila de la orden dentro de la transacción. Comprueba que el intento pertenezca a la orden. Si ya tiene un resultado, compara el contenido persistido antes de comprobar el estado vigente. Una repetición equivalente devuelve el intento original, incluso si existe un intento posterior. Compara `retryAt` por instante y mantén el identificador de correlación de la reserva como evidencia del intento.

Para un cierre nuevo, exige el intento activo, una orden `PROCESSING` y la marca de posible envío. Deriva el estado de la orden, guarda el intento cerrado, incrementa la versión de la orden e inserta `PAYMENT_STATUS_CHANGED` en `outbox_event`. Las tres escrituras se confirman o revierten juntas. Usa un `eventId` por fila y la restricción única de `paymentId` y versión. Guarda tipo, estado, motivo, `retryAt` cuando aplica, correlación e instante del evento. Las órdenes `DEFERRED` reciben el mismo `retryAt` en la orden, el intento y el evento.

| Escenario | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|
| Confirmación del core · Positivo | `EXECUTION_CONFIRMED`, `coreCode="00"` y `coreReference` si existe. | Cierra el intento y guarda la evidencia comunicada. | `201`, `EXECUTED` y un evento para la nueva versión. |
| Rechazo previo temporal · Positivo | `NOT_SENT`, `CORE_NIGHT_WINDOW` o `CORE_TPS_QUOTA_EXCEEDED` y `retryAt` válido. | Cierra el intento y guarda la fecha mínima en las tres escrituras. | `201`, `DEFERRED` y un evento de ese estado. |
| Rechazo SOAP definitivo · Negativo de negocio | `NOT_SENT` con `INVALID_SOAP_OPERATION`, sin `retryAt`. | Registra la evidencia de no envío del contrato. | `201`, `FAILED` y un evento de ese estado. |
| Timeout ambiguo o error 99 · Negativo de negocio | `UNKNOWN` con `CORE_RESPONSE_TIMEOUT` o `CORE_GENERAL_ERROR` con `coreCode="99"`. | Conserva el resultado incierto en el intento. La orden queda fuera de nuevas reservas. | `201`, `PENDING_RECONCILIATION` y un evento. La consulta de la orden devuelve `200` con ese estado. |
| Repetir un resultado guardado · Positivo | Repite el mismo cierre, incluso tras un intento posterior. | Recupera el intento cerrado sin incrementar la versión ni insertar un evento. | `200` y el resultado del intento original. |
| Cambiar un resultado guardado · Negativo | Envía otro resultado al mismo intento cerrado. | Conserva el resultado y la versión registrados. | `409 PAYMENT_ATTEMPT_RESULT_CONFLICT`. |
| Cerrar sin marca · Negativo | Resultado válido para un intento activo que todavía no tiene `possibleSendAt`. | Rechaza el cierre y deja orden, intento y Outbox sin cambios. | `409 PAYMENT_DISPATCH_MARK_REQUIRED`. |
| Enviar un resultado incoherente · Negativo | `UNKNOWN` con `retryAt` o `NOT_SENT` temporal sin `retryAt`. | Valida la variante de resultado del OpenAPI. | `400 INVALID_REQUEST`. |

### Ejemplos reutilizables

Usa `paymentId=9a682c35-52df-4ad5-93c8-54ce39230ec4` y `X-Correlation-Id: demo-e03-001` para el ejemplo base. Copia el `attemptId` devuelto por la reserva cuando reproduzcas el flujo.

`examples/registerPayment/alta_orden_req.json`

```json
{
  "sourceAccount": "00001234",
  "destinationAccount": "00102030",
  "destinationBankCode": "002",
  "amount": "125.50",
  "currency": "USD"
}
```

Usa el siguiente contenido por archivo de resultado. Para el caso de diferimiento manual, genera un `retryAt` verificable en el momento de ejecutar la prueba.

| Archivo en `examples/recordAttemptResult/` | Cuerpo JSON |
|---|---|
| `cierre_ejecutado_req.json` | `{"outcome":"EXECUTION_CONFIRMED","coreCode":"00","coreReference":"CORE-000001"}` |
| `cierre_diferido_ventana_req.json` | `{"outcome":"NOT_SENT","reasonCode":"CORE_NIGHT_WINDOW","retryAt":"2026-12-14T01:30:00-05:00"}` |
| `cierre_diferido_cupo_req.json` | `{"outcome":"NOT_SENT","reasonCode":"CORE_TPS_QUOTA_EXCEEDED","retryAt":"2026-12-13T10:15:01-05:00"}` |
| `cierre_fallido_req.json` | `{"outcome":"NOT_SENT","reasonCode":"INVALID_SOAP_OPERATION"}` |
| `cierre_timeout_req.json` | `{"outcome":"UNKNOWN","reasonCode":"CORE_RESPONSE_TIMEOUT"}` |
| `cierre_codigo_99_req.json` | `{"outcome":"UNKNOWN","reasonCode":"CORE_GENERAL_ERROR","coreCode":"99"}` |

Completa `alta_orden_conflicto_req.json` con los mismos campos del alta y `amount="126.50"`. Crea los ejemplos de respuesta completa en la carpeta de su operación dentro de `examples/` a partir del OpenAPI, incluidos alta, reserva, marca, cierre, consulta pendiente y Problem Details. En particular, una orden nueva tiene versión `1`, su primera reserva versión `2` y su primer cierre versión `3`. Un reenvío del registro de resultado conserva esa versión. Reutiliza una copia del ejemplo manual cuando una prueba automática necesite el mismo JSON.

`examples/getPayment/orden_pendiente_res.json` ilustra el `200` de consulta tras registrar el timeout.

```json
{
  "paymentId": "9a682c35-52df-4ad5-93c8-54ce39230ec4",
  "status": "PENDING_RECONCILIATION",
  "version": 3,
  "createdAt": "2026-12-13T10:14:50-05:00",
  "updatedAt": "2026-12-13T10:15:08-05:00",
  "transfer": {
    "sourceAccount": "00001234",
    "destinationAccount": "00102030",
    "destinationBankCode": "002",
    "amount": "125.50",
    "currency": "USD"
  },
  "lastAttempt": {
    "attemptId": "27834d36-6e30-46c3-91a7-82b775a8a9b1",
    "attemptNumber": 1,
    "correlationId": "demo-e03-001",
    "reservedAt": "2026-12-13T10:15:00-05:00",
    "possibleSendAt": "2026-12-13T10:15:00-05:00",
    "completedAt": "2026-12-13T10:15:08-05:00",
    "resultingStatus": "PENDING_RECONCILIATION",
    "result": {"outcome": "UNKNOWN", "reasonCode": "CORE_RESPONSE_TIMEOUT"}
  }
}
```

`examples/reservePayment/orden_no_reservable_res.json` ilustra el `409` al intentar otra reserva de esa orden.

```json
{
  "type": "urn:bancointernacional:arquetipo:payment-store:problem:payment-not-reservable",
  "title": "Orden no reservable",
  "status": 409,
  "detail": "El estado actual de la orden impide iniciar otro intento.",
  "reasonCode": "PAYMENT_NOT_RESERVABLE",
  "correlationId": "demo-e03-002"
}
```

## 4. Requerimientos no funcionales y errores

| Nombre | Descripción | Cómo se implementa |
|---|---|---|
| Reserva concurrente | Una sola reserva confirmada por orden elegible. | Actualización condicional H2 e inserción del intento en la misma transacción. Verifica dos peticiones simultáneas contra H2 real. |
| Atomicidad del cierre | Intento, orden y Outbox reflejan el mismo resultado. | Serializa por orden, aplica el cambio de estado, y guarda el evento de la versión en una transacción. Comprueba el estado y las filas persistidas con H2. |
| Idempotencia | Repetir alta, marca o resultado conserva la identidad y los efectos ya confirmados. | Usa las claves de orden e intento, compara los datos y conserva el resultado original. Para Outbox aplica la unicidad de `payment_id` y `payment_version`. |
| Manejo del resultado incierto | La orden es consultable y queda fuera de nuevas reservas ante `UNKNOWN`. | Persiste `PENDING_RECONCILIATION` y la evidencia del intento. Comprueba el `409` al intentar reservar de nuevo. |
| Trazabilidad | Un identificador relaciona los pasos del intento y sus registros. | Reutiliza `X-Correlation-Id` o genera un UUID si falta. Devuélvelo en respuestas exitosas y de error, persiste la correlación de la reserva en intento y Outbox, y límpiala del contexto de logging al finalizar. Registra operación, duración y resultado sin números de cuenta, credenciales ni cuerpos completos. |
| Precisión y fechas | Las cuentas preservan su representación y las fechas definen un instante comparable. | Usa texto para cuentas y códigos, `BigDecimal` y `DECIMAL(19,2)` para importe, y tiempos ISO 8601 con desplazamiento. Controla el reloj en las pruebas. |
| Operación local | El módulo inicia y conserva datos con un procedimiento reproducible. | Configura H2 en archivo e inicializa con `schema.sql`. Documenta ruta de base, arranque, parada e inspección después de reiniciar. |

Usa `application/problem+json` con `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId`. Agrega `instance` cuando corresponda y `retryAt` solo para el conflicto de reserva prematura. Genera mensajes sin datos sensibles ni trazas internas. Aplica los códigos según las operaciones del YAML.

| HTTP | `reasonCode` | Ejemplo de condición |
|---|---|---|
| `400` | `INVALID_REQUEST` | UUID mal formado, importe inválido o resultado incompatible con su variante. |
| `404` | `PAYMENT_NOT_FOUND`, `PAYMENT_ATTEMPT_NOT_FOUND` | Orden inexistente o intento que no pertenece al pago. |
| `409` | `PAYMENT_DATA_CONFLICT`, `PAYMENT_NOT_RESERVABLE`, `PAYMENT_RETRY_NOT_DUE` | Alta con datos distintos, estado inelegible o fecha mínima futura. |
| `409` | `PAYMENT_ATTEMPT_NOT_ACTIVE`, `PAYMENT_DISPATCH_MARK_REQUIRED`, `PAYMENT_ATTEMPT_RESULT_CONFLICT` | Primera escritura sobre intento inactivo, cierre sin marca o cambio de resultado ya persistido. |
| `500` | `PAYMENT_STORE_ERROR` | Fallo de infraestructura en la operación de persistencia. |

## 5. Pruebas unitarias automáticas

Usa JUnit y reloj controlado cuando corresponda. Implementa como máximo **10 casos unitarios efectivos**, contando cada variante parametrizada. Prioriza las siguientes reglas en el dominio o en el caso de uso aislado.

| Prueba | Descripción y escenario | Arrange | Act | Assert |
|---|---|---|---|---|
| `comparaDatosDeAltaPorValorDecimal` | Alta idempotente con distinto formato de importe. | Dos entradas iguales salvo `125.5` y `125.50`, con cuentas con cero inicial. | Compara datos de la orden. | Equivalencia decimal y cuentas preservadas. |
| `admiteDiferidaEnRetryAt` | Límite inclusivo de reserva. | Orden `DEFERRED` e instante igual a `retryAt`. | Evalúa elegibilidad. | La orden es elegible. |
| `rechazaDiferidaAntesDeRetryAt` | Reserva prematura. | Orden `DEFERRED` e instante anterior a `retryAt`. | Evalúa elegibilidad. | La orden queda diferida y conserva la fecha mínima. |
| `confirmaEjecucion` | Core confirma con `00`. | Resultado confirmado con referencia. | Deriva el cierre. | Estado `EXECUTED` y referencia preservada. |
| `difiereRechazoTemporal` | Ventana y cupo, dos variantes efectivas. | `NOT_SENT` con cada motivo temporal y `retryAt`. | Deriva el cierre. | `DEFERRED` y el mismo instante de fecha mínima. |
| `registraFalloPorOperacionInvalida` | Rechazo previo definitivo. | `INVALID_SOAP_OPERATION` con `NOT_SENT`. | Deriva el cierre. | `FAILED` sin fecha de nuevo intento. |
| `clasificaResultadoIncierto` | Timeout y código 99, dos variantes efectivas. | `UNKNOWN` con cada motivo y `coreCode="99"` donde aplica. | Deriva el cierre. | `PENDING_RECONCILIATION` y evidencia preservada. |
| `comparaRetryAtPorInstante` | Repetición del mismo diferimiento con otro desplazamiento. | Dos resultados con el mismo instante de `retryAt` expresado con `Z` y `-05:00`. | Compara el resultado recibido con el persistido. | Los resultados son equivalentes. |

## 6. Pruebas de integración automáticas con dobles

Implementa como máximo **5 casos de integración efectivos**. Integra controlador, validación, mapeador, manejo de errores y caso de uso mediante `MockMvc` en el mismo proceso. Usa un doble en memoria para el puerto de persistencia. Aísla la configuración JDBC y la inicialización SQL de estas suites. Ejecútalas sin H2, sin base externa, sin listener HTTP/SOAP y sin levantar MockServer. Los asserts de escritura describen efectos simulados; la comprobación de la transacción y la concurrencia en H2 se hace con el recorrido manual.

| Prueba | Descripción y escenario | Arrange | Mock que implementa | Act | Assert |
|---|---|---|---|---|---|
| `registraOrdenConLocationYCorrelacionIT` | Alta REST y contrato de respuesta. | UUID nuevo, JSON válido y correlación conocida. | Puerto de órdenes vacío con alta exitosa. | `PUT` de alta. | `201`, `Location`, correlación y orden aprobada con datos intactos. |
| `rechazaReservaDePagoInciertoIT` | Una orden incierta queda fuera de reserva. | Orden `PENDING_RECONCILIATION` con un intento cerrado. | Puerto que devuelve estado no elegible y conserva sus filas simuladas. | `POST` de reserva. | `409`, Problem Details y ningún nuevo intento en el doble. |
| `recuperaMarcaExistenteIT` | Idempotencia de la marca. | Intento que ya tiene `possibleSendAt`. | Puerto que devuelve la marca original. | `PUT` de marca para el mismo intento. | `200` y fecha original, con una sola marca simulada. |
| `registraTimeoutYExponeEstadoEnConsultaIT` | Registro de resultado incierto y lectura posterior. | Orden activa y marcada, con contexto de correlación. | Doble transaccional que recibe resultado, estado y evento y permite consultar la orden. | `PUT` de resultado `UNKNOWN` y `GET` del pago. | `201` en el cierre, solicitud de un evento de la nueva versión, `200` y `PENDING_RECONCILIATION` en la consulta. |
| `devuelveCierreRepetidoSinOtroEventoIT` | Repetición de un resultado ya guardado. | Intento cerrado con resultado equivalente. | Puerto con el intento original y el evento existente. | `PUT` del mismo resultado. | `200`, mismo intento y una sola fila de evento en el doble. |

## 7. README, archivos de ejemplo y ejecución en Windows

Entrega `README.md` en el módulo. Incluye arquitectura funcional y tecnológica, responsabilidades, los casos de uso y sus escenarios positivos y negativos, los requerimientos no funcionales y las tablas de pruebas. Incluye una tabla de configuración efectiva con puerto, dirección, URL H2, usuario local, modo de inicialización y ruta del archivo. Guarda los JSON manuales en `examples/<operationId>/` con sufijos `_req.json` y `_res.json`. Usa `src/test/resources/` para los datos exclusivos de las suites.

Configura Surefire para `*Test` y Failsafe para `*IT`. Define `skipUnitTests=false` por defecto y enlázalo al `skipTests` de Surefire solamente. Documenta estos comandos desde `payment-store/` con las versiones y el artefacto reales.

```powershell
java -version
.\mvnw.cmd -version
.\mvnw.cmd clean compile
.\mvnw.cmd test
.\mvnw.cmd verify '-DskipUnitTests=true'
.\mvnw.cmd clean verify
.\mvnw.cmd clean package
.\mvnw.cmd spring-boot:run
java -jar .\target\payment-store.jar
```

Para cada escenario manual, deja un comando `curl.exe` completo con preparación, URL, método, identificadores, `X-Correlation-Id`, `Content-Type: application/json` cuando aplica, `--include` y `--data-binary` para los JSON. Usa una orden nueva por escenario, salvo cuando la prueba requiera repetir una solicitud. Documenta el estado HTTP y los datos que deben observarse. Para el recorrido de timeout usa esta secuencia base y explica cómo tomar el `attemptId` del `lastAttempt` devuelto por la reserva.

```powershell
$api = 'http://127.0.0.1:8083/internal/v1/payments'
$paymentId = [guid]::NewGuid().ToString()
$cid = 'demo-e03-001'
$payment = "$api/$paymentId"

curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\alta_orden_req.json'
curl.exe --include --request POST "$payment/attempts" --header "X-Correlation-Id: $cid"
$attemptId = Read-Host 'attemptId devuelto en lastAttempt'
$attempt = "$payment/attempts/$attemptId"
curl.exe --include --request PUT "$attempt/dispatch-marker" --header "X-Correlation-Id: $cid"
curl.exe --include --request PUT "$attempt/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\recordAttemptResult\cierre_timeout_req.json'
curl.exe --include "$payment" --header "X-Correlation-Id: $cid"
curl.exe --include --request POST "$payment/attempts" --header "X-Correlation-Id: $cid"
```

Detalla estas comprobaciones con el servicio levantado sobre **H2 real**.

1. **DDL original.** Usa el driver H2 resuelto por el módulo para ejecutar `src/main/resources/schema.sql` contra una base H2 de archivo de verificación bajo `target/`. Puedes usar `org.h2.tools.RunScript`. Inspecciona que existan las tres tablas. Levanta el JAR con la base de la demo y verifica que el inicializador llegue a la API. Registra comando y resultado observados.
2. **Reserva concurrente.** Sobre una orden aprobada, usa dos solicitudes `POST` en paralelo desde PowerShell, por ejemplo con `Start-Job`. Captura cada respuesta con su código HTTP y correlación. Debe haber un `201` y un `409`, una sola fila de intento y versión `2`. Incluye cómo recibir y limpiar los trabajos.
3. **Fecha mínima.** Para una orden diferida, usa un `retryAt` calculado al ejecutar la prueba. Comprueba el conflicto antes del instante y el `201` al alcanzarlo o superarlo. El nuevo intento recibe otro UUID y el siguiente `attemptNumber`.
4. **Timeout, código 99 y Outbox.** Envía la marca y el JSON de resultado correspondiente. Verifica `PENDING_RECONCILIATION` en la consulta y `409` al reservar de nuevo. Repite el `PUT` de resultado y verifica `200` con el mismo intento. En H2 comprueba que la versión y la única fila `PAYMENT_STATUS_CHANGED` de esa versión se conservan.
5. **Persistencia y evidencias.** Detén el servicio con `Ctrl+C` antes de abrir el mismo archivo desde otro proceso. Usa el Shell del driver H2 con la URL efectiva y `IFEXISTS=TRUE` para consultar `payment_order`, `payment_attempt` y `outbox_event` por `payment_id`. Muestra estado, versión, número de intento, marcas y motivos técnicos. Reinicia con la misma ruta y verifica que la consulta recupere el estado anterior.

El README debe distinguir qué se comprobó en las suites con dobles y qué se observó en H2. Para la demostración integrada posterior, explica que la cadena `core-adapter → core-connector → core-mock` aporta los resultados reportados por el ejecutor. El mock simula el débito con una demora superior a los 8 segundos de espera del conector. En la prueba directa de este módulo, los JSON del README reproducen esos resultados con `curl.exe`.

## 8. Entrega y criterios de aceptación

- Entrega únicamente los cambios de implementación del módulo `payment-store/`, con POM, Wrapper, código, configuración, ejemplos y README. Conserva los contratos canónicos y el DDL acordado.
- Demuestra que las cinco operaciones respetan el OpenAPI, incluidos `Location`, Problem Details, campos condicionales y `X-Correlation-Id`. Las validaciones no exponen datos sensibles.
- Verifica una reserva ganadora, la marca persistida antes de poder cerrar, los cuatro estados de resultado y la idempotencia del cierre. Verifica que `UNKNOWN` deje una orden consultable y que un nuevo intento de reserva reciba `409`.
- Comprueba en H2 real la creación de tablas, la persistencia en archivo y la correspondencia entre intento cerrado, estado y evento de la misma versión. Registra la ruta del archivo de la demo y las evidencias de Outbox.
- Reporta los comandos ejecutados, los resultados efectivos de compilación y de las dos suites, el conteo de casos, la ruta del JAR y las comprobaciones manuales ejecutadas. Para cada validación pendiente, identifica el impedimento concreto.
