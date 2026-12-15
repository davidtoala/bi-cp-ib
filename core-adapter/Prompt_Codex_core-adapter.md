# Implementar `core-adapter` con el contrato OpenAPI vigente

Implementa `core-adapter`, la API System interna que adapta REST/JSON a SOAP 1.1 en el arquetipo de pagos de Banco Internacional. Trabaja en `core-adapter/`, relativo a la raíz común que contiene `core-connector/`. Usa el `pom.xml` existente como punto de partida. Entrega código ejecutable, pruebas, ejemplos y un README para Windows PowerShell.

## 1. Arquitectura, responsabilidades y estructura

El flujo monetario es `transfer-executor → core-adapter → core-connector → core-mock`. `transfer-executor` solicita la ejecución de una orden aprobada. La consulta de `core-adapter` entrega evidencia por cuenta y fecha para la conciliación. El flujo de pagos decide y persiste el estado de la orden. `core-connector` aplica la cuota y la ventana nocturna y realiza el envío al core.

El adaptador valida la entrada REST, conserva la correlación, construye el SOAP de la operación e invoca al conector. Lee el estado HTTP, el cuerpo y el tipo de contenido de la respuesta SOAP, incluidos los HTTP `500`. Convierte esa evidencia en la respuesta JSON o Problem Details indicada en el OpenAPI. Una entrada inválida genera cero llamadas a `core-connector`. Cada solicitud de ejecución válida genera como máximo una llamada al conector, con reintentos y redirecciones automáticos deshabilitados. La ejecución incierta se entrega al flujo de pagos para conciliación.

Usa **Java 25 LTS, Spring Boot 4.2.0, Apache Maven 3.10.3 con Maven Wrapper, Clean Architecture y DDD**. Conserva las coordenadas vigentes del módulo. Si se debe completar el POM de partida, usa `ec.com.bancointernacional:core-adapter:1.0-SNAPSHOT`. Usa `ec.com.bancointernacional.coreadapter` como paquete base y genera `target/core-adapter.jar` con el plugin de Spring Boot. Comprueba el JDK, la distribución del Wrapper y la resolución de las dependencias. Si alguna de esas comprobaciones falla, reporta la coordenada o distribución y el error observado.

Usa Spring MVC para la entrada REST y un cliente HTTP configurable para SOAP, con control explícito de espera, reintentos y redirecciones. La demo funciona sobre HTTP en `127.0.0.1`, sin autenticación, autorización técnica, HTTPS ni mTLS. Separa los casos de uso, el puerto saliente, los mapeadores SOAP y la entrada REST. Usa Java puro para los datos de la operación y los resultados de ejecución. Aplica DDD a los tipos y reglas que el adaptador necesita, como importe, cuenta, evidencia y certeza del envío.

```text
core-adapter/
├── pom.xml
├── mvnw.cmd
├── .mvn/wrapper/
├── contracts/
│   └── core-adapter.openapi.yaml
├── src/main/java/ec/com/bancointernacional/coreadapter/
│   ├── domain/                    # Datos de transferencia y resultado
│   ├── application/               # Ejecutar, consultar y puerto saliente
│   ├── infrastructure/inbound/    # REST, validación, correlación y Problem Details
│   ├── infrastructure/outbound/   # Cliente HTTP y mapeo SOAP
│   ├── configuration/            # Configuración y composición de dependencias
│   └── CoreAdapterApplication.java
├── src/main/resources/
├── src/test/java/
├── src/test/resources/soap/
├── examples/
│   ├── executeTransfer/
│   └── queryTransfers/
└── README.md
```

## 2. Contratos y mapeos

### API First y ubicación de contratos

Usa `core-adapter/contracts/core-adapter.openapi.yaml` como fuente de verdad del contrato REST. Implementa sus métodos, rutas, esquemas, cabeceras, tipos de contenido, semántica y ejemplos. Si el archivo llega adjunto con un sufijo de descarga, ubica la copia canónica bajo ese nombre, conservando su contenido. El prompt y las pruebas deben corresponder a la versión vigente del YAML.

Los contratos SOAP canónicos se leen desde el módulo hermano. Las rutas de esta tabla son relativas a `core-adapter/`.

| Insumo | Ruta |
|---|---|
| WSDL de ejecución | `../core-connector/contracts/core/WS_Transferencia.wsdl` |
| WSDL de consulta | `../core-connector/contracts/core/WS_ConsultaTransferencia.wsdl` |
| SOAP Fault de ventana nocturna | `../core-connector/contracts/connector/CORE_NIGHT_WINDOW.soap.xml` |
| SOAP Fault de cuota B2B | `../core-connector/contracts/connector/CORE_TPS_QUOTA_EXCEEDED.soap.xml` |

Configura las pruebas para acceder a esos archivos desde la raíz del módulo, por ejemplo mediante una propiedad Maven con base en `${project.basedir}`. Carga los contratos SOAP de referencia desde `core-connector/contracts/`. Los mapeos se ejecutan dentro del JAR mediante el código del adaptador. Mantén las modificaciones dentro de `core-adapter/`.

### Operaciones y entrada REST

| Entrada REST | Operación y ruta SOAP en `core-connector` | `SOAPAction` |
|---|---|---|
| `POST /internal/v1/transfers` (`executeTransfer`) | `WS_Transferencia`, `POST /soap/WS_Transferencia` | `urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia` |
| `GET /internal/v1/transfers` (`queryTransfers`) | `WS_ConsultaTransferencia`, `POST /soap/WS_ConsultaTransferencia` | `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia` |

- Valida el POST según `TransferRequest`. Recibe como texto `sourceAccount`, `destinationAccount`, `amount` y `currency`. `destinationBankCode` es opcional. Aplica las restricciones del YAML sobre dígitos de cuenta, código de banco no vacío, importe positivo con hasta dos decimales y moneda `USD`. Rechaza importes o cuentas enviados como números JSON. Usa `BigDecimal` para la precisión monetaria y serializa el importe en notación decimal ordinaria, sin redondeo.
- Valida el GET con `sourceAccount` y `date` obligatorios en query. Valida calendario y formato `AAAA-MM-DD`. Envía la fecha indicada como día de `America/Guayaquil`, sin ajustarla al reloj del servidor. El GET se consume con sus filtros en la URL.
- Devuelve `400` con `application/problem+json`, `reasonCode=INVALID_REQUEST` y cero llamadas salientes ante una entrada inválida. Conserva el formato `ProblemDetails` del OpenAPI también para errores previos a la ejecución del caso de uso.

### Conversión y validación SOAP

- Construye SOAP 1.1 document/literal con `Content-Type: text/xml; charset=UTF-8`. Usa el orden y los nombres calificados de los XSD. En ejecución mapea `sourceAccount`, `destinationAccount`, `destinationBankCode`, `amount` y `currency` a `cuentaOrigen`, `cuentaDestino`, `codigoBancoDestino`, `importe` y `moneda`. Si el código de banco se omite, omite el elemento SOAP. En consulta mapea a `cuentaOrigen` y `fecha`. Conserva los ceros iniciales.
- Usa el namespace de transferencia `urn:bancointernacional:arquetipo:core:transferencia:v1` y el de consulta `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1`. Los prefijos XML pueden variar. Serializa con un escritor XML y analiza con acceso a DTD, entidades y recursos externos deshabilitado. Verifica que exista un único elemento de operación o Fault en `Body`.
- Lee el cuerpo SOAP de los errores HTTP. Identifica los Faults propios del conector por `Envelope/Body/Fault/detail/connectorFault` en `urn:bancointernacional:arquetipo:core-connector:fault:v1`, con sus hijos calificados. Los Faults propios usan HTTP `500`. Interpreta `code` y `dispatchStatus` y aplica los requisitos de `retryAt` del contrato. Usa el QName y los valores de los campos para decidir.
- Reconoce ventana y cuota solo si el Fault contiene el motivo acordado, `dispatchStatus=NOT_SENT` y `retryAt` válido con desplazamiento horario. `INVALID_SOAP_OPERATION` requiere `NOT_SENT` y omite `retryAt`. `CORE_RESPONSE_TIMEOUT` y `CORE_TRANSPORT_ERROR` requieren `UNKNOWN` y omiten `retryAt`. Conserva el valor original de la fecha después de validarlo. Un detalle propio que incumple el contrato se trata como `INVALID_SOAP_RESPONSE`.
- Valida el estado HTTP y la operación SOAP juntos. Las respuestas de negocio válidas llegan con HTTP `200` y una operación que corresponde a la solicitada. Un XML inválido, incompleto o con datos incompatibles con el contrato es un fallo de dependencia. Un Fault SOAP genérico válido queda sujeto al mapeo del caso de uso correspondiente. Usa los mensajes de negocio y Faults de los contratos originales como referencia de pruebas.

## 3. Casos de uso y escenarios

Usa los ejemplos del OpenAPI como cuerpos REST completos. Los ejemplos de éxito, lista vacía y Problem Details se encuentran en la respuesta correspondiente de cada operación. Usa datos sintéticos para los XML de pruebas y valida sus elementos de negocio con los XSD canónicos.

### CU01 · Ejecutar una transferencia

Valida la instrucción, la transforma a `WS_Transferencia` y devuelve el resultado que esté sustentado por la evidencia recibida.

Datos de entrada de referencia para `transferenciaInterbancaria` en el YAML. La variante interna omite `destinationBankCode`.

```json
{
  "sourceAccount": "00001234",
  "destinationAccount": "00102030",
  "destinationBankCode": "002",
  "amount": "125.50",
  "currency": "USD"
}
```

| Escenario | Tipo | Descripción y entrada | Comportamiento y validaciones | Salida REST y ejemplo |
|---|---|---|---|---|
| E01 · Confirmación del débito | Positivo | POST válido y HTTP `200` del conector con `WS_TransferenciaResponse` y `codigoRespuesta=00`. | Realiza una llamada y valida la respuesta de ejecución. Conserva la referencia cuando esté presente. | `200` con `outcome=EXECUTION_CONFIRMED` y `coreCode="00"`. Ejemplo `200` del POST. |
| E02 · Entrada inválida | Negativo | POST con `sourceAccount` ausente, importe `0`, `125.501` o datos de otro tipo JSON. | Valida antes de enviar. Cero llamadas a `core-connector`. | `400`, `INVALID_REQUEST`. Ejemplo `InvalidRequest` del OpenAPI. |
| E03 · Ventana nocturna | Negativo | POST válido y Fault canónico `CORE_NIGHT_WINDOW`. | Valida el rechazo previo `NOT_SENT` con `retryAt`. El adaptador hizo una llamada al conector, que rechazó antes de enviar al core. | `503`, `outcome=NOT_SENT`, `reasonCode=CORE_NIGHT_WINDOW`, `retryAt` original. Ejemplo `503` del POST. |
| E04 · Cuota B2B agotada | Negativo | POST válido y Fault canónico `CORE_TPS_QUOTA_EXCEEDED`. | Interpreta el rechazo previo. Conserva fecha y desplazamiento. | `429`, `outcome=NOT_SENT`, `reasonCode=CORE_TPS_QUOTA_EXCEEDED`, `retryAt` original. Ejemplo `429` del POST. |
| E05 · Operación SOAP incompatible | Negativo | Fault propio `INVALID_SOAP_OPERATION` con `NOT_SENT`. | Identifica el rechazo técnico previo al envío. | `500`, `outcome=NOT_SENT`, `reasonCode=INVALID_SOAP_OPERATION`, sin `retryAt`. Ejemplo `operacionSoapIncompatible`. |
| E06 · Código general del core | Negativo | HTTP `200` del conector con SOAP de ejecución válido y `codigoRespuesta=99`. | Conserva el código de negocio y clasifica el débito como incierto. | `500`, `outcome=UNKNOWN`, `reasonCode=CORE_GENERAL_ERROR`, `coreCode="99"`. Ejemplo `codigoGeneral99`. |
| E07 · Fault genérico del core | Negativo | SOAP Fault válido del core con evidencia inconcluyente. | Clasifica el resultado incierto. | `500`, `outcome=UNKNOWN`, `reasonCode=CORE_SOAP_FAULT`. Ejemplo `faultGenerico`. |
| E08 · Transporte interrumpido | Negativo | Fault `CORE_TRANSPORT_ERROR` o interrupción posterior a la invocación sin evidencia concluyente. | Conserva la incertidumbre y termina con una sola invocación saliente. | `502`, `outcome=UNKNOWN`, `reasonCode=CORE_TRANSPORT_ERROR`. Ejemplo `falloTransporte`. |
| E09 · Respuesta SOAP incompatible o incompleta | Negativo | XML inválido, respuesta de otra operación o Fault propio de rechazo temporal sin `retryAt`. | Rechaza la respuesta como evidencia concluyente. | `502`, `outcome=UNKNOWN`, `reasonCode=INVALID_SOAP_RESPONSE`. Ejemplo `respuestaInvalida`. |
| E10 · Timeout después de un posible envío | Negativo | Fault `CORE_RESPONSE_TIMEOUT` o vencimiento de la espera del adaptador. | Identifica dónde venció la espera. Termina después de una sola invocación y entrega el resultado incierto. | `504`, `outcome=UNKNOWN`, `reasonCode=CORE_RESPONSE_TIMEOUT` o `CONNECTOR_RESPONSE_TIMEOUT`, según corresponda. Ejemplos `timeoutEnElCore` y `timeoutAlEsperarAlConector`. |

Ejemplo de confirmación.

```json
{
  "outcome": "EXECUTION_CONFIRMED",
  "coreCode": "00",
  "coreReference": "CORE-000001"
}
```

Ejemplo de HTTP `504` con `Content-Type: application/problem+json`.

```json
{
  "type": "urn:bancointernacional:arquetipo:core-adapter:problem:core-response-timeout",
  "title": "Tiempo de respuesta del core agotado",
  "status": 504,
  "detail": "El conector agotó su espera y el resultado del débito sigue incierto.",
  "reasonCode": "CORE_RESPONSE_TIMEOUT",
  "correlationId": "demo-transferencia-001",
  "outcome": "UNKNOWN"
}
```

`retryAt` se incluye en E03 y E04, conforme al OpenAPI. Ante `UNKNOWN`, el flujo de pagos registra `PENDING_RECONCILIATION` y consulta evidencia. `NON_EXECUTION_CONFIRMED` permanece reservado en la documentación del contrato para evidencia explícita de no ejecución en una versión futura.

### CU02 · Consultar evidencia por cuenta y fecha

Envía `WS_ConsultaTransferencia` con la cuenta de origen y el día solicitado y devuelve todas las coincidencias informadas por el core. Mapea cada registro a `coreReference`, `sourceAccount`, `destinationAccount`, `destinationBankCode` cuando exista, `amount`, `currency` y `executedAt`. Conserva el desplazamiento informado en `fechaHoraEjecucion` y el orden de la respuesta. El GET exitoso incluye `Cache-Control: no-store`.

| Escenario | Tipo | Descripción y entrada | Comportamiento y validaciones | Salida REST y ejemplo |
|---|---|---|---|---|
| C01 · Evidencia encontrada | Positivo | GET con `sourceAccount=00001234` y `date=2026-12-13`. El SOAP devuelve registros. | Conserva los filtros y devuelve cada transferencia con sus campos. | `200` con `transfers`. Ejemplo `conCoincidencias`. |
| C02 · Búsqueda sin coincidencias | Positivo | GET válido y contenedor SOAP `transferencias` vacío. | Procesa la respuesta válida. | `200` con `{"transfers":[]}`. Ejemplo `sinCoincidencias`. |
| C03 · Filtros inválidos | Negativo | Falta `date` o la fecha es `2026-02-30`. | Valida antes de llamar. Cero invocaciones al conector. | `400`, `INVALID_REQUEST`. Ejemplo `InvalidRequest`. |
| C04 · Cuota B2B agotada | Negativo | GET válido y Fault propio `CORE_TPS_QUOTA_EXCEEDED`. | Interpreta el rechazo de consulta y conserva la fecha mínima. | `429`, `reasonCode=CORE_TPS_QUOTA_EXCEEDED` y `retryAt`. Ejemplo `429` del GET. |
| C05 · Operación SOAP incompatible | Negativo | Fault propio `INVALID_SOAP_OPERATION`. | Clasifica el fallo técnico de integración. | `500`, `reasonCode=INVALID_SOAP_OPERATION`. Ejemplo `500` del GET. |
| C06 · Fallo de dependencia | Negativo | Fault genérico, respuesta SOAP inválida o interrupción de transporte. | Identifica `CORE_SOAP_FAULT`, `INVALID_SOAP_RESPONSE` o `CORE_TRANSPORT_ERROR` según la evidencia. | `502` con el motivo aplicable. Ejemplo `502` del GET. |
| C07 · Timeout de consulta | Negativo | Fault `CORE_RESPONSE_TIMEOUT` o vencimiento de la espera del adaptador. | Entrega el fallo técnico de la consulta. | `504` con `CORE_RESPONSE_TIMEOUT` o `CONNECTOR_RESPONSE_TIMEOUT`. Ejemplo `504` del GET. |

Usa `application/json` para los éxitos y `application/problem+json` para los errores. Los Problem Details de consulta representan errores técnicos de búsqueda. Solo las respuestas de ejecución que lo definen en el YAML llevan `outcome`. Una búsqueda exitosa vacía se distingue de un error y se entrega como evidencia al consumidor.

## 4. Requerimientos no funcionales

| Nombre | Descripción | Cómo se implementa |
|---|---|---|
| Consistencia API First | La interfaz coincide con el contrato interno vigente. | Implementa la ruta y ambos métodos, tipos de entrada, campos, estados, cabeceras y ejemplos según el YAML. Verifica los casos con respuestas JSON y Problem Details. |
| Resiliencia monetaria | Una ejecución incierta conserva su significado sin producir un segundo envío. | Una sola llamada como máximo por POST válido. Deshabilita reintentos y redirecciones. Separa errores de validación, evidencia de rechazo previo y fallos ambiguos. |
| Tiempo de espera | El adaptador tiene margen para recibir el Fault técnico del conector. | Externaliza tiempo de conexión y espera de respuesta. Usa `12s` de espera en la demo con el conector configurado a `8s`. |
| Fidelidad de los datos | Cuentas, códigos, importes y fechas conservan su significado de extremo a extremo. | Tipos de texto para cuentas y códigos, `BigDecimal` para importes, fecha local para consulta y desplazamiento original en fechas de ejecución y reintento. Comprueba la estructura XML contra los WSDL en pruebas. |
| Trazabilidad | La secuencia REST y SOAP comparte el mismo identificador. | Conserva el `X-Correlation-Id` recibido conforme al contrato o genera uno si se omite. Propágalo al conector y devuélvelo en el éxito o error. El `correlationId` de Problem Details coincide con la cabecera. |
| Registro mínimo | El diagnóstico se apoya en información técnica. | Registra operación, duración, estado, resultado o motivo y correlación. Limpia el contexto al terminar la solicitud. Excluye cuentas, cadenas de consulta con datos bancarios, cuerpos JSON/XML, credenciales y datos personales de logs de aplicación, acceso y transporte. |
| Modelo de errores | Los consumidores distinguen fallos de entrada, rechazos previos, incertidumbre y fallos de consulta. | Construye Problem Details a partir del YAML. Usa `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId`. Usa `outcome`, `retryAt` y `coreCode` solo cuando correspondan. Igualdad entre `status` y el HTTP de la respuesta. |
| Operabilidad local | La demo se puede ejecutar con configuración Windows. | Externaliza dirección, puerto, URL del conector y tiempos de espera. Mantén un JAR ejecutable y documenta comandos y escenarios reproducibles. |

## 5. Pruebas unitarias automáticas

Implementa estos **9 casos unitarios** con JUnit Jupiter. Usa los mapeadores y políticas reales y dobles para el transporte cuando corresponda. Mantén estas pruebas independientes del arranque de Spring y dentro del límite de 10 casos efectivos.

| Nombre | Descripción | Arrange | Act | Assert |
|---|---|---|---|---|
| `mapeaTransferenciaInternaSinCodigoDeBanco` | Mapeo de la variante interna de E01. | Datos de `transferenciaInterna` del YAML, con cuentas y monto como texto. | Construye el XML de ejecución. | `cuentaOrigen` y `cuentaDestino` conservan sus ceros. El XML contiene el importe esperado y omite `codigoBancoDestino`. |
| `rechazaImporteCero` | Regla de importe positivo de E02. | Importe `"0.00"`. | Valida la entrada. | La validación rechaza el importe. |
| `rechazaImporteConTresDecimales` | Límite de precisión de E02. | Importe `"125.501"`. | Valida la entrada. | La validación rechaza el importe. |
| `clasificaCodigo99ComoUnknown` | Error general del core de E06. | Respuesta de ejecución SOAP válida con `codigoRespuesta=99`. | Adapta la respuesta. | HTTP `500`, `UNKNOWN`, `CORE_GENERAL_ERROR` y `coreCode="99"`. |
| `mapeaCuotaDeConsultaConRetryAt` | Rechazo de consulta de C04. | Fault de cuota leído desde `core-connector/contracts/connector/`. | Adapta la respuesta de consulta. | HTTP `429`, `CORE_TPS_QUOTA_EXCEEDED` y `retryAt` original. El Problem Details de consulta omite `outcome`. |
| `clasificaFaultTemporalIncompletoComoRespuestaInvalida` | Protección de E09 ante un Fault de ventana incompleto. | Copia en memoria del Fault de ventana a la que se retira `retryAt`. | Adapta la respuesta de ejecución. | HTTP `502`, `UNKNOWN`, `INVALID_SOAP_RESPONSE`, sin `retryAt`. |
| `mapeaOperacionSoapIncompatibleComoNotSent` | Conserva la evidencia previa al envío de E05. | Fault técnico de conector `INVALID_SOAP_OPERATION`, `NOT_SENT`, sin `retryAt`. | Adapta la respuesta de ejecución. | HTTP `500`, `NOT_SENT`, mismo `reasonCode` y ausencia de `retryAt`. |
| `devuelveListaVaciaEnConsultaValida` | Consulta exitosa sin registros de C02. | SOAP válido con contenedor `transferencias` vacío. | Adapta la consulta. | Resultado exitoso con `transfers=[]`. |
| `clasificaTimeoutLocalSinReenvio` | Vencimiento de espera del adaptador en E10. | Solicitud válida y puerto saliente que lanza una excepción de espera de respuesta al conector. | Ejecuta el caso de uso. | HTTP `504`, `UNKNOWN`, `CONNECTOR_RESPONSE_TIMEOUT` y una sola invocación al puerto. |

## 6. Pruebas de integración automáticas con dobles en memoria

Implementa estos **5 casos de integración** como `*IT`. Usa `MockMvc` con controlador, validación REST, correlación, casos de uso, mapeadores y traducción de errores reales, y sustituye el transporte saliente del conector por un doble. Ejecuta las pruebas en el mismo proceso, sin base de datos, sin abrir puertos y sin iniciar MockServer, `core-connector` ni `core-mock`. Captura las solicitudes salientes y valida el elemento del `Body` contra el XSD del WSDL correspondiente. Comprueba los estados HTTP, las cabeceras, los campos y los valores pactados en el OpenAPI.

| Nombre | Descripción | Arrange | Mock que implementa | Act | Assert |
|---|---|---|---|---|---|
| `ejecutaTransferenciaInterbancariaYPropagaCorrelacionIT` | E01 del controlador hasta el transporte. | JSON `transferenciaInterbancaria` y `X-Correlation-Id=demo-transferencia-001`. | Captura ruta, SOAP, `Content-Type`, `SOAPAction` y correlación. Devuelve HTTP `200` con SOAP válido `00` y `CORE-000001`. | Ejecuta `POST /internal/v1/transfers`. | Una invocación a `/soap/WS_Transferencia`, XML válido con los datos del JSON, ID igual en ambos tramos, HTTP `200`, `EXECUTION_CONFIRMED`, `coreCode="00"` y referencia. |
| `devuelveNotSentPorVentanaConRetryAtOriginalIT` | E03 con el Fault real de referencia del conector. | POST válido y ejemplar `CORE_NIGHT_WINDOW.soap.xml` leído del módulo hermano. | Devuelve HTTP `500`, tipo SOAP y el Fault canónico. Cuenta las invocaciones. | Ejecuta el POST. | Una llamada al conector, HTTP `503` y Problem Details `NOT_SENT`, `CORE_NIGHT_WINDOW`, fecha original y correlación en cabecera y cuerpo. |
| `devuelveUnknownPorTimeoutDelCoreSinReenvioIT` | E10 con timeout ya clasificado por el conector. | POST válido y Fault SOAP `CORE_RESPONSE_TIMEOUT` con `UNKNOWN`. | Devuelve de inmediato el Fault HTTP `500` y registra las llamadas. | Ejecuta el POST una vez. | HTTP `504`, Problem Details con `UNKNOWN`, `CORE_RESPONSE_TIMEOUT`, correlación, ausencia de `retryAt` y una sola invocación monetaria. |
| `consultaPorCuentaYFechaYConservaRegistrosIT` | C01 con varias coincidencias. | GET con cuenta `00001234` y fecha `2026-12-13`. Prepara una respuesta SOAP con dos registros sintéticos. | Captura operación, filtros y cabeceras y devuelve HTTP `200` con los registros. | Ejecuta `GET /internal/v1/transfers` con los parámetros indicados. | Una invocación a `/soap/WS_ConsultaTransferencia`, `SOAPAction` correcto, cuenta y fecha exactas, HTTP `200`, `Cache-Control: no-store` y ambos registros con su desplazamiento. |
| `rechazaEntradaRestInvalidaSinInvocarAlConectorIT` | E02 de extremo a extremo dentro del módulo. | JSON del ejemplo interbancario con `sourceAccount` ausente. | Puerto espía sin respuesta configurada. | Ejecuta el POST inválido. | HTTP `400`, `application/problem+json`, `INVALID_REQUEST`, correlación y cero invocaciones al conector. |

Las pruebas en memoria comprueban llamadas al conector. Los conteos de invocaciones recibidas por el core simulado se verifican con la cadena real en las pruebas manuales.

## 7. Ejemplos y README para Windows

Entrega `README.md` con la arquitectura, responsabilidades, casos de uso con escenarios positivos y negativos, requerimientos no funcionales, tablas de pruebas, configuración y pasos en PowerShell. Usa `contracts/core-adapter.openapi.yaml` como referencia de los ejemplos y resultados REST. Incluye las rutas relativas de los contratos SOAP del módulo hermano.

### Archivos reproducibles

| Archivo o grupo | Uso |
|---|---|
| `examples/executeTransfer/transferencia_interbancaria_req.json` | Copia el ejemplo `transferenciaInterbancaria` del OpenAPI. Se usa con `curl.exe` y en las pruebas que necesiten ese cuerpo. |
| `examples/executeTransfer/transferencia_interna_req.json` | Copia el ejemplo `transferenciaInterna` del OpenAPI. Comparte la respuesta de confirmación con la solicitud interbancaria. |
| `examples/executeTransfer/transferencia_invalida_req.json` | Parte del mismo ejemplo y omite `sourceAccount`. Se usa para demostrar E02. |
| `examples/executeTransfer/*_res.json` y `examples/queryTransfers/*_res.json` | Cuerpos de respuesta por operación para los escenarios del OpenAPI. Usa un archivo por motivo de error y conserva los dos ejemplos `200` de consulta. |
| `src/test/resources/soap/` | XML sintéticos de éxito `00`, error `99`, consultas con registros o vacías y Faults técnicos de timeout e incompatibilidad. Usa el orden y los namespaces de los WSDL. |
| Faults de ventana y cuota | Lee los XML canónicos directamente de `../core-connector/contracts/connector/`. Para el caso incompleto genera la variante en memoria a partir del archivo de referencia. |

Reutiliza los mismos JSON si se usan en pruebas manuales y automáticas. El ejemplo de GET se expresa con parámetros de URL. Usa como resultados esperados los ejemplos completos de `200`, `400`, `429`, `500`, `502`, `503` y `504` definidos para cada operación del YAML.

### Parámetros de demostración

Los valores siguientes son predeterminados locales y deben poder configurarse. Mantén la URL base relativa de la especificación OpenAPI.

| Parámetro | Predeterminado | Formato y ejemplo |
|---|---|---|
| `server.address` | `127.0.0.1` | Dirección de loopback. |
| `server.port` | `8082` | Puerto TCP. `--server.port=8082`. |
| `adapter.connector.base-url` | `http://127.0.0.1:8081` | URL HTTP base de `core-connector`. `--adapter.connector.base-url=http://127.0.0.1:8081`. |
| `adapter.connector.connect-timeout` | `1s` | Duración positiva de conexión. `--adapter.connector.connect-timeout=1s`. |
| `adapter.connector.response-timeout` | `12s` | Duración positiva de espera. `--adapter.connector.response-timeout=12s`. |

Documenta las propiedades efectivas y sus valores predeterminados en `application.yml` y en el README. La URL base apunta al conector. El conector tiene su propia URL del core. Identifica en consola el puerto y el perfil de arranque con información técnica apta para la demo.

### Verificar y ejecutar desde `core-adapter/`

Configura Surefire para `*Test` y Failsafe para `*IT`. Ejecuta Failsafe en `integration-test` y `verify`. Define `skipUnitTests=false` por defecto y vincúlalo a `skipTests` solo en Surefire. Usa los siguientes comandos en Windows PowerShell y explica en el README qué ejecuta cada uno.

```powershell
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd clean compile
.\mvnw.cmd clean package
.\mvnw.cmd test
.\mvnw.cmd verify '-DskipUnitTests=true'
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run
java -jar .\target\core-adapter.jar
```

`spring-boot:run` y `java -jar` son alternativas. Detén los procesos con `Ctrl+C`. Documenta la raíz de ejecución, los reportes de las dos suites y cómo comprobar el JAR en `target/`.

### Levantar la cadena para las pruebas manuales

Usa tres procesos con los JAR de los módulos correspondientes. El escenario base usa el instante fijo `2026-12-13T15:15:00Z` para que las transferencias y consultas compartan un día de Guayaquil. Espera la disponibilidad indicada por cada proceso. En las pruebas de cuota reserva la primera invocación del conector para el escenario.

En la terminal de `core-mock/`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
```

En la terminal de `core-connector/`.

```powershell
java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z
```

En la terminal de `core-adapter/`.

```powershell
java -jar .\target\core-adapter.jar --server.port=8082 --adapter.connector.base-url=http://127.0.0.1:8081
```

Si cambias puertos, ajusta la base del conector y la URL REST del cliente. Ejecuta los ejemplos desde otra terminal PowerShell en `core-adapter/`. Usa `--include` para observar estado y cabeceras. Configura la espera de `curl.exe` con margen sobre los `12s` del adaptador.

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
    param([string]$Id)

    curl.exe --silent --show-error --include --retry 0 --max-time 20 `
        --get "$url" `
        --header "X-Correlation-Id: $Id" `
        --data-urlencode 'sourceAccount=00001234' `
        --data-urlencode 'date=2026-12-13'
}
```

### Reproducir los escenarios manuales

Incluye en el README el arranque completo de cada variante, la petición, los datos de entrada y el resultado esperado. Parte de procesos nuevos para cada escenario, salvo donde se requiera conservar un débito. En todos los casos verifica el `X-Correlation-Id` de respuesta.

| Escenario | Preparación y llamada PowerShell | Evidencia esperada |
|---|---|---|
| E01 y C01 · Transferencia confirmada y consulta | Usa el arranque base. Ejecuta `Invoke-TransferDemo 'demo-e01'` y luego `Invoke-QueryDemo 'demo-c01'` en la misma instancia. | `200 EXECUTION_CONFIRMED` y consulta `200` con la misma referencia. El GET incluye `Cache-Control: no-store`. |
| C02 · Consulta vacía | Usa un `core-mock` nuevo en `SUCCESS` y ejecuta `Invoke-QueryDemo 'demo-c02'` antes de transferir. | `200` con `transfers=[]`. |
| E02 y C03 · Datos inválidos | Ejecuta `Invoke-TransferDemo 'demo-e02' '.\examples\executeTransfer\transferencia_invalida_req.json'`. Para C03, usa el curl del GET con `date=2026-02-30`. | `400 INVALID_REQUEST` por cada petición y cero llamadas del adaptador al conector para esas peticiones. |
| E03 · Ventana nocturna | Reinicia el conector con perfil `local` y `--connector.demo.fixed-instant=2026-12-13T04:30:00Z`. Ejecuta `Invoke-TransferDemo 'demo-e03'`. | `503 NOT_SENT`, `CORE_NIGHT_WINDOW` y `retryAt=2026-12-13T01:30:00-05:00`. El contador de transferencias del core simulado no aumenta. |
| E04 y C04 · Cuota agotada | Reinicia el conector con el instante base y `--connector.quota.requests-per-second=1`. Usa `Invoke-QueryDemo 'demo-ocupa-cupo'` para consumir la admisión. Ejecuta `Invoke-TransferDemo 'demo-e04'` y `Invoke-QueryDemo 'demo-c04'`. | La primera consulta devuelve `200`. La transferencia devuelve `429 NOT_SENT` y la consulta siguiente devuelve `429` de consulta, ambas con `CORE_TPS_QUOTA_EXCEEDED` y `retryAt`. El core simulado solo recibió la consulta admitida. |
| E06 · Código general `99` | Reinicia `core-mock` con `--scenario=GENERAL_ERROR` y ejecuta `Invoke-TransferDemo 'demo-e06'` con el conector en horario habilitado. | `500 UNKNOWN`, `CORE_GENERAL_ERROR`, `coreCode="99"`. Se observa una sola transferencia. |
| E08 y C06 · Fallo de transporte | Conserva el conector en horario habilitado, detén `core-mock` y ejecuta `Invoke-TransferDemo 'demo-e08'` y `Invoke-QueryDemo 'demo-c06-transporte'`. | `502 CORE_TRANSPORT_ERROR`. La ejecución incluye `UNKNOWN`. |
| C06 · Fault del core al consultar | Reinicia `core-mock` con `--scenario=SUCCESS --query-error=true`. Ejecuta `Invoke-QueryDemo 'demo-c06-fault'`. | `502 CORE_SOAP_FAULT`. Se distingue de la consulta vacía. |

Para **E10**, reinicia `core-mock` con un débito que se registra antes de perder la respuesta desde la perspectiva del cliente. Mantén el conector con espera de `8s` y el adaptador con espera de `12s`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z
```

Desde la terminal de peticiones, ejecuta la transferencia una vez. Consulta la misma instancia tras recibir el `504`.

```powershell
$tiempo = [Diagnostics.Stopwatch]::StartNew()
Invoke-TransferDemo 'demo-e10'
$tiempo.Stop()
"Segundos hasta el error HTTP: $($tiempo.Elapsed.TotalSeconds)"
Invoke-QueryDemo 'demo-e10-consulta'
```

Verifica `504 UNKNOWN` con `reasonCode=CORE_RESPONSE_TIMEOUT`, la consulta `200` con el débito y **una sola llamada a `WS_Transferencia` en el contador de `core-mock`**. La consulta usa su propio contador. El adaptador entrega la evidencia sin reenviar la transferencia.

Para los Faults y fallos que requieran sustituir la respuesta del conector, describe la entrada, la salida esperada del OpenAPI y la verificación con dobles. Identifica en el README cuáles se reproducen con la cadena existente. Por ejemplo, el SOAP incompatible y el Fault incompleto se verifican con sus pruebas unitarias. El timeout local se verifica haciendo fallar la espera del puerto en memoria. Usa los ejemplos del YAML para documentar variantes de error que el simulador disponible no emita.

## 8. Entrega y criterios de aceptación

- `core-adapter/` contiene el código, la configuración, el Maven Wrapper, los ejemplos, las pruebas y el README. El empaquetado genera `target/core-adapter.jar`.
- El POST y el GET implementan exactamente el OpenAPI vigente. Las respuestas `500` distinguen `NOT_SENT` de `UNKNOWN`. Los errores temporales de rechazo previo conservan la fecha original y los fallos de consulta mantienen su propio formato.
- Las solicitudes SOAP coinciden con los WSDL y las respuestas se interpretan con el contrato de `core-connector`. Los WSDL y Faults canónicos se leen del módulo hermano. El contrato REST se conserva en `core-adapter/contracts/core-adapter.openapi.yaml`.
- La validación REST produce cero llamadas al conector cuando falla. Una ejecución incierta produce una sola invocación monetaria. El mismo `X-Correlation-Id` aparece en la llamada saliente y la respuesta, con registros sin datos sensibles.
- La suite contiene 9 casos unitarios y 5 de integración en memoria. El README documenta cómo ejecutarlas y cómo reproducir los recorridos disponibles en Windows PowerShell.
- Ejecuta compilación, empaquetado y ambas suites con Maven Wrapper. Reproduce las pruebas manuales con la cadena real cuando el entorno lo permita. Reporta los comandos ejecutados, los resultados observados, la ruta del JAR y cualquier impedimento concreto. Limita los cambios al módulo solicitado.
