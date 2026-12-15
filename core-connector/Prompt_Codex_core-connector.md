# Implementar `core-connector`

Implementa `core-connector`, la API System que concentra el acceso SOAP al core simulado en el arquetipo de pagos de Banco Internacional. Trabaja en `core-connector/`, relativo a la raíz del repositorio. Usa el POM existente como punto de partida si está disponible y crea el módulo en esa carpeta si falta. Entrega código ejecutable, pruebas, contratos, ejemplos XML y README. El alcance funcional comprende `WS_Transferencia` y `WS_ConsultaTransferencia`.

## 1. Arquitectura, responsabilidades y estructura

### Arquitectura funcional

El recorrido es `core-adapter → core-connector → core-mock`. Los dos tramos usan SOAP 1.1 por HTTP. `core-adapter` consume el contrato del conector y hace la adaptación con JSON. `core-connector` mantiene las reglas de admisión, el cupo y las conexiones al core. `core-mock` simula el débito y la consulta de evidencia. Las decisiones sobre estados, idempotencia y conciliación de órdenes pertenecen al flujo de pagos.

1. Recibe la solicitud y establece la correlación. Identifica la operación por ruta, `SOAPAction` y el nombre calificado del elemento del `Body`.
2. Para una transferencia, comprueba la ventana nocturna antes de consumir cupo. Para ambas operaciones, aplica el cupo B2B compartido. Un rechazo previo termina aquí con cero llamadas al transporte del core.
3. Reenvía los bytes originales con el pool correspondiente. Una solicitud admitida genera una única invocación del transporte. Configura el cliente saliente para que un timeout, un error de conexión o una redirección no produzcan otro POST.
4. Si recibe una respuesta HTTP del core, reenvía su estado, cuerpo y tipo de contenido. Si se pierde la respuesta tras un posible envío, devuelve un Fault técnico con `dispatchStatus=UNKNOWN`. El conector puede acreditar el rechazo previo o el resultado técnico del reenvío. La ejecución se acredita con evidencia del core.

Dos solicitudes entrantes son dos admisiones independientes. `X-Correlation-Id` identifica la secuencia para trazabilidad. La protección ante un resultado incierto consiste en que el conector no repite su envío y el flujo de pagos resuelve la incertidumbre antes de decidir el estado.

### Arquitectura tecnológica

Usa **Java 25 LTS, Spring Boot 4.2.0, Apache Maven 3.10.3 con Maven Wrapper, Clean Architecture y DDD**. Parte de `ec.com.bancointernacional:core-connector:1.0-SNAPSHOT` y del paquete `ec.com.bancointernacional.coreconnector`, de acuerdo con el POM de partida. Genera `target/core-connector.jar` con el plugin de Spring Boot. Verifica las versiones del JDK y del Wrapper y la resolución de dependencias. Reporta la distribución o coordenada y el error observado si el entorno impide resolver una versión.

Expón el servicio local en `127.0.0.1` sobre HTTP, sin autenticación, autorización técnica, HTTPS ni mTLS. Usa Spring MVC para la entrada HTTP/SOAP y un cliente HTTP con pools explícitos, como Apache HttpClient 5, para el transporte. Aplica DDD al modelo técnico de operaciones, ventana, admisión y certeza de envío. Implementa esas reglas en Java puro con un reloj inyectable. Coloca el procesamiento HTTP, XML y la configuración Spring en los adaptadores y la configuración.

Usa esta estructura como referencia y conserva las piezas compatibles que ya existan.

```text
core-connector/
├── pom.xml
├── mvnw.cmd
├── .mvn/wrapper/
├── contracts/
│   ├── core/
│   │   ├── WS_Transferencia.wsdl
│   │   └── WS_ConsultaTransferencia.wsdl
│   └── connector/
│       ├── CORE_NIGHT_WINDOW.soap.xml
│       └── CORE_TPS_QUOTA_EXCEEDED.soap.xml
├── src/main/java/ec/com/bancointernacional/coreconnector/
│   ├── domain/                # Operaciones y políticas de ventana y admisión
│   ├── application/           # Caso de uso de reenvío y puerto de transporte
│   ├── infrastructure/in/     # Adaptador HTTP/SOAP, correlación y Faults propios
│   ├── infrastructure/out/    # Transporte HTTP y pools
│   ├── configuration/         # Composición de dependencias
│   └── CoreConnectorApplication.java
├── src/main/resources/
├── src/test/java/
├── src/test/resources/
├── examples/
│   ├── WS_Transferencia/
│   └── WS_ConsultaTransferencia/
└── README.md
```

## 2. Contratos y reglas de reenvío

Copia los dos WSDL y los dos SOAP Fault adjuntos byte a byte bajo los nombres canónicos del árbol. Si la descarga agrega `(1)` al nombre, usa el nombre canónico en el repositorio. Las fechas de los Fault adjuntos sirven para ejemplos con reloj controlado. Las respuestas de ejecución calculan su propia fecha mínima.

| Operación | Método y ruta local en `core-connector` | Ruta relativa en `core-mock` | `SOAPAction` |
|---|---|---|---|
| `WS_Transferencia` | `POST /soap/WS_Transferencia` | `/soap/WS_Transferencia` | `urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia` |
| `WS_ConsultaTransferencia` | `POST /soap/WS_ConsultaTransferencia` | `/soap/WS_ConsultaTransferencia` | `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia` |

- Recibe SOAP 1.1 document/literal con `Content-Type: text/xml; charset=UTF-8`. Admite `text/xml` con charset UTF-8 explícito o implícito. Conserva `Content-Type`, `SOAPAction` y `X-Correlation-Id` al reenviar. Compara el valor de `SOAPAction` con o sin comillas y exige un único elemento de operación en el `Body`, con el namespace y nombre local del WSDL. Usa una configuración XML que impida resolver DTD y entidades externas.
- Usa el mismo caso de uso de reenvío para las dos operaciones, con la correspondencia ruta, acción, tipo de flujo y destino definida en el conector. Obtén el host del core de la configuración y compón la ruta saliente a partir de la operación identificada. Reenvía el cuerpo original sin reconstruir XML, cambiar prefijos ni normalizar espacios.
- `WS_Transferencia` recibe `cuentaOrigen`, `cuentaDestino`, `codigoBancoDestino` opcional, `importe` positivo con hasta dos decimales y `moneda=USD`. La respuesta del core simulado puede contener `00` y `referenciaCore` o `99` sin referencia. Reenvía ambos casos sin cambiar su significado. El core valida los campos de negocio.
- `WS_ConsultaTransferencia` recibe `cuentaOrigen` y `fecha` en formato `AAAA-MM-DD`. Entrega todas las coincidencias que informe el core, con la referencia, las cuentas, el banco cuando aplique, el importe, la moneda y la fecha de ejecución. Un contenedor `transferencias` vacío es una respuesta exitosa de consulta. El conector entrega la evidencia al consumidor.
- Reenvía el status HTTP, cuerpo y `Content-Type` de las respuestas recibidas del core, incluidos HTTP `500` con SOAP Fault de origen y HTTP `200` con código `99`. Configura el cliente para leer el cuerpo de las respuestas de error y tratarlas como respuestas del core. Propaga la correlación de la solicitud como cabecera en la respuesta al consumidor.

### Modelo estándar de errores SOAP

Usa HTTP `500`, `Content-Type: text/xml; charset=UTF-8` y `Envelope/Body/Fault` de SOAP 1.1 en los Fault propios. Escribe `faultcode`, `faultstring` y `detail` según SOAP 1.1. El QName de `faultcode` es `Server` para fallos de política o transporte y `Client` para incoherencia de entrada SOAP. Dentro de `detail`, identifica `connectorFault` y sus hijos mediante `urn:bancointernacional:arquetipo:core-connector:fault:v1`. Devuelve `code`, `dispatchStatus` y, en ventana y cuota, `retryAt` en ese orden. Usa mensajes breves, sin datos sensibles. Los clientes identifican los elementos por nombre local y namespace.

| Condición | HTTP | `code` | `dispatchStatus` | `retryAt` |
|---|---:|---|---|---|
| Ventana nocturna, según XML adjunto | `500` | `CORE_NIGHT_WINDOW` | `NOT_SENT` | Obligatorio. Próxima apertura local a las 01:30. |
| Cupo B2B agotado, según XML adjunto | `500` | `CORE_TPS_QUOTA_EXCEEDED` | `NOT_SENT` | Obligatorio. Primera expiración que permita solicitar admisión otra vez. |
| Timeout de respuesta, convención interna propuesta para la demo | `500` | `CORE_RESPONSE_TIMEOUT` | `UNKNOWN` | Omitido. |
| Fallo de transporte sin respuesta ni certeza de no envío, convención interna propuesta | `500` | `CORE_TRANSPORT_ERROR` | `UNKNOWN` | Omitido. |
| Ruta habilitada con acción, envolvente u operación SOAP incoherente, convención interna propuesta | `500` | `INVALID_SOAP_OPERATION` | `NOT_SENT` | Omitido. |

Los tres códigos propuestos pertenecen al contrato técnico del conector. Documenta esta sección en el README para que `core-adapter` la reutilice. Un rechazo `NOT_SENT` de entrada con `INVALID_SOAP_OPERATION` carece de condición temporal. Un timeout en una consulta es un fallo técnico de consulta. Un timeout en una transferencia indica ejecución incierta. Ni el Fault de timeout ni los demás Fault técnicos se representan como `codigoRespuesta` del core.

Para los rechazos de entrada HTTP aplica `404` para ruta desconocida, `405` con `Allow: POST` para método no admitido en ruta habilitada y `415` para tipo de contenido no admitido. Usa `400` para XML mal formado. Devuelve cuerpo vacío en esos cuatro rechazos y conserva `X-Correlation-Id`. Valida en orden de ruta, método, tipo de contenido, sintaxis XML y correspondencia SOAP. Los rechazos de entrada generan cero llamadas al core y preservan el cupo. Los Faults de origen se reenvían con el estado y cuerpo que informe el core.

### Aplicación de las políticas

- **Ventana monetaria.** Usa `America/Guayaquil` como zona predeterminada. Bloquea el envío desde las 23:00 inclusive hasta las 01:30 exclusive. A partir de las 23:00, `retryAt` corresponde a las 01:30 del día siguiente. Después de medianoche, corresponde a las 01:30 del mismo día. Una consulta sigue a la política de cupo y al servicio de destino.
- **Cupo B2B.** Usa un límite configurable de solicitudes admitidas en una ventana deslizante de un segundo, compartida por ambos flujos. Mantén el control atómico y en memoria para una sola instancia. Un límite de `1` permite una admisión en ese segundo, aunque la otra operación use otro pool. Al agotarse, calcula `retryAt` a partir del vencimiento de la admisión más antigua. La marca indica cuándo volver a solicitar admisión. El presupuesto B2B se asigna dentro de los 50 TPS compartidos por los canales nuevos. Mantén el cupo consumido cuando la llamada admitida falle, pues pudo llegar al core.
- **Transporte.** Reutiliza dos pools acotados, uno monetario y uno de consulta. Configura espera para adquirir conexión, tiempo de conexión y espera de respuesta. El valor de espera de respuesta es `8s` en la demo. Desactiva los reintentos y redirecciones del cliente. Clasifica la falta de respuesta como `UNKNOWN` cuando el envío pudo haberse efectuado o el transporte no aporta certeza suficiente. Devuelve los Faults de ventana y cuota antes de invocar al puerto de transporte.

## 3. Casos de uso y escenarios

Usa los XML de la sección 7 como entradas y salidas de ejemplo. En todas las respuestas devuelve el `X-Correlation-Id` de la secuencia. El conteo de invocaciones se verifica para la operación y solicitud bajo prueba.

### CU01 · Reenviar una transferencia

Recibe una solicitud SOAP de transferencia, aplica las políticas de admisión y devuelve la respuesta del core o un Fault del conector.

| Escenario | Tipo | Descripción | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|---|---|
| T01 · Ejecución confirmada | Positivo | Reenvío normal en horario habilitado. | `transferencia_req.xml`, `SOAPAction` de transferencia, cuenta `00001234`, importe `125.50`, `core-mock` en `SUCCESS`. | Valida la operación, obtiene cupo y usa el pool monetario con un envío. | HTTP `200`, `transferencia_00_res.xml` como ejemplo, con `00` y `referenciaCore`. |
| T02 · Error general del core | Negativo | El core devuelve código general `99`. | Misma solicitud, horario habilitado, cupo disponible y `core-mock` en `GENERAL_ERROR`. | Reenvía una sola vez y conserva la respuesta recibida. | HTTP `200`, `transferencia_99_res.xml`, sin referencia. La evidencia es insuficiente para confirmar no ejecución. |
| T03 · Ventana nocturna | Negativo | Transferencia a las 23:30 locales. | Solicitud de T01 a `2026-12-12T23:30:00-05:00`. | Evalúa la ventana antes del cupo. Cero invocaciones de transferencia al core. | HTTP `500`, `CORE_NIGHT_WINDOW.soap.xml`, `NOT_SENT`, `retryAt=2026-12-13T01:30:00-05:00`. |
| T04 · Cupo agotado por el otro flujo | Negativo | Una consulta consumió el único cupo del segundo. | Solicitud de T01 a `2026-12-13T10:15:00-05:00`, límite `1`, después de admitir `consulta_req.xml` en el mismo instante. | El pool monetario dispone de conexión, pero la admisión B2B está agotada. Cero envíos de esa transferencia. | HTTP `500`, `CORE_TPS_QUOTA_EXCEEDED.soap.xml`, `NOT_SENT`, `retryAt=2026-12-13T10:15:01-05:00`. |
| T05 · Timeout con ejecución incierta | Negativo | Se pierde la respuesta de una transferencia que pudo ejecutarse. | Solicitud de T01, `core-mock` en `AMBIGUOUS_TIMEOUT`, demora de 15 s y espera de respuesta de 8 s. | Realiza una invocación, vence la espera y termina el reenvío. Una consulta posterior en la misma instancia recupera el débito simulado. | HTTP `500`, `timeout_del_core_res.xml`, `CORE_RESPONSE_TIMEOUT`, `UNKNOWN`, sin `retryAt`. El conteo de `WS_Transferencia` queda en uno. |
| T06 · Fallo de transporte sin evidencia concluyente | Negativo | La dependencia no entrega una respuesta HTTP utilizable. | Solicitud de T01 en horario habilitado y doble de transporte que devuelve un fallo de E/S, o simulador detenido en la prueba manual. | La aplicación invoca el puerto de transporte una vez. Sin evidencia de despacho, conserva la clasificación conservadora. | HTTP `500`, `error_de_transporte_res.xml`, `CORE_TRANSPORT_ERROR`, `UNKNOWN`, sin `retryAt`. |

### CU02 · Reenviar una consulta de transferencias

Recibe la cuenta de origen y la fecha. Aplica el cupo, reenvía por el pool de consulta y entrega al consumidor el resultado del core.

| Escenario | Tipo | Descripción | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|---|---|
| C01 · Consulta con evidencia durante la ventana nocturna | Positivo | Busca un débito asociado a la cuenta de origen y a la fecha. | `consulta_req.xml`, acción de consulta, cuenta `00001234`, fecha `2026-12-13`. Genera antes un débito T01 para esos datos. | Obtiene cupo para consultar durante la ventana, reenvía una vez y devuelve la evidencia completa. | HTTP `200`, `consulta_con_registro_res.xml` como ejemplo. Conserva el cuerpo y la referencia asignada por el simulador. |
| C02 · Consulta sin coincidencias | Positivo | El core devuelve una lista vacía. | Solicitud de C01 con `core-mock` recién iniciado, sin débitos. | Reenvía el filtro recibido y la respuesta sin transformación. | HTTP `200`, `consulta_vacia_res.xml`. |
| C03 · Consulta rechazada por cupo | Negativo | El cupo se agotó antes del segundo envío de consulta. | Misma solicitud dos veces, límite `1` y reloj en `2026-12-13T10:15:00-05:00`. | Admite la primera. Rechaza la segunda antes de invocar al transporte. | Primera HTTP `200`. Segunda HTTP `500`, `CORE_TPS_QUOTA_EXCEEDED.soap.xml`, `NOT_SENT`, `retryAt=2026-12-13T10:15:01-05:00`. Cero envíos de la solicitud rechazada. |
| C04 · Fault original del core | Negativo | El core simula un error al consultar. | Solicitud de C01, `core-mock` con `--query-error=true` y cupo disponible. | Reenvía la consulta una vez. Conserva el Fault SOAP y su HTTP `500`. | HTTP `500`, cuerpo original de `core-mock`, con `faultcode` SOAP `Server`. Usa `fault_del_core_res.xml` como ejemplo ilustrativo. |

### CU03 · Rechazar una entrada incompatible

Valida los controles comunes de entrada del conector antes de aplicar las políticas y reenviar.

| Escenario | Tipo | Descripción | Datos de entrada | Comportamiento y validaciones | Datos de salida |
|---|---|---|---|---|---|
| E01 · Selector SOAP inconsistente | Negativo | Una transferencia intenta ingresar por la ruta de consulta. | Ruta y `SOAPAction` de consulta, con el cuerpo de `transferencia_req.xml`. | El nombre calificado del `Body` no corresponde a la ruta. Rechaza antes de usar cupo o invocar al core. | HTTP `500`, `selector_incompatible_res.xml`, `Client`, `INVALID_SOAP_OPERATION`, `NOT_SENT`. |
| E02 · Entrada HTTP o XML inválida | Negativo | La petición falla antes de identificar la operación. | Ruta `/soap/Inexistente`, `GET` en una ruta habilitada, `Content-Type: application/json` con `{}`, o XML truncado en `xml_truncado_req.xml`. Usa una variante por solicitud. | Valida ruta, método, tipo de contenido y sintaxis en el orden definido. Cero envíos al core por cada variante. | HTTP `404`, `405` con `Allow: POST`, `415` o `400`, respectivamente. Cuerpo vacío. |

## 4. Requerimientos no funcionales

| Nombre | Descripción | Cómo se implementa |
|---|---|---|
| Resiliencia monetaria | Un fallo ambiguo conserva la incertidumbre y no dispara otro POST. | Una invocación al puerto por solicitud admitida. Reintentos y redirecciones deshabilitados. Espera de respuesta configurable de 8 s. Fault `UNKNOWN` tras un posible envío. |
| Control de capacidad | Ambas operaciones comparten el presupuesto B2B. | Admisión atómica con ventana deslizante de un segundo. Límite configurable dentro de 50 TPS y calculado por instancia. Rechazo inmediato y `retryAt` calculado con un reloj inyectable. |
| Aislamiento de flujos | El agotamiento de conexiones en un flujo queda acotado a su pool. | Dos pools reutilizables y acotados con espera de adquisición y conexión configurable. El cupo B2B se aplica a ambos. Libera los recursos HTTP al detener la aplicación. |
| Fidelidad del contrato SOAP | El transporte conserva los mensajes originales del core y del consumidor. | Valida identidad de la operación y transmite los bytes originales, cabeceras SOAP permitidas y estado HTTP. Usa los WSDL y sus XSD para validar ejemplos y pruebas de contrato. |
| Trazabilidad | El mismo identificador permite seguir una solicitud por adaptador, conector y core. | Conserva un `X-Correlation-Id` válido o genera un UUID si falta. Propágalo al core y devuélvelo siempre al consumidor. Inclúyelo en el contexto de logging y límpialo al terminar. Verifica entrada, salida y Fault en pruebas. |
| Registros sin datos sensibles | La operación se puede diagnosticar con datos técnicos. | Registra operación, duración, estado técnico, certeza de envío cuando aplique y correlación. Excluye cuerpos SOAP, números de cuenta, credenciales y datos personales de logs de aplicación y del cliente HTTP. |
| Errores interoperables | El consumidor distingue un rechazo local, una respuesta de origen y una falta de respuesta. | Aplica el modelo de Fault, código y certeza de la sección 2. Conserva la respuesta del core cuando exista. Registra el conteo de llamadas en las pruebas. |
| Operabilidad local | La misma implementación admite pruebas manuales deterministas. | Externaliza puerto, URL, zona, cupo, tamaños de pool y tiempos. En el perfil `local`, permite fijar el reloj de ventana y cupo para el README. La espera del cliente HTTP usa tiempo real. |

## 5. Pruebas unitarias automáticas

Implementa estos **7 casos unitarios** con JUnit Jupiter. Usa dobles donde se indique y mantén las pruebas de políticas independientes de Spring. Ejecuta las variantes como casos efectivos sin superar el máximo de 10.

| Nombre | Descripción | Arrange | Act | Assert |
|---|---|---|---|---|
| `bloqueaTransferenciaDesdeLas2300` | Límite inicial de T03. | Zona `America/Guayaquil`, reloj a `2026-12-12T23:00:00-05:00` y operación monetaria. | Evalúa la ventana. | Rechazo y próxima apertura `2026-12-13T01:30:00-05:00`. |
| `calculaReaperturaDelMismoDiaTrasMedianoche` | Cálculo de fecha después de medianoche. | Reloj a `2026-12-13T00:45:00-05:00`. | Evalúa transferencia. | Rechazo y apertura a las 01:30 del 13. |
| `admiteTransferenciaALas0130` | Límite de reapertura. | Reloj a `2026-12-13T01:30:00-05:00`. | Evalúa transferencia. | Ventana abierta. |
| `liberaCupoAlVencerUnSegundo` | Determinismo de `retryAt` en T04 y C03. | Límite `1`, reloj controlable, una admisión en `10:15:00-05:00`. | Solicita admisión a `10:15:00.999` y otra a `10:15:01.000` con la misma zona. | Primero rechaza con `retryAt=10:15:01-05:00` y luego admite al vencer la ventana. |
| `respetaCupoB2bConSolicitudesConcurrentes` | Límite agregado concurrente. | Límite `2`, reloj fijo y cuatro solicitudes de ambos flujos coordinadas con una barrera. | Solicita las cuatro admisiones concurrentes con plazo acotado. | Exactamente dos admisiones y dos rechazos. |
| `rechazaOperacionEnElBodyDistintaDeLaRuta` | Evita tratar un débito como consulta, E01. | Ruta y acción de consulta y `transferencia_req.xml`. | Valida la identidad SOAP de la operación. | Devuelve error `INVALID_SOAP_OPERATION` antes de admisión. |
| `conservaUnknownAnteUnFalloDeTransporteSinCerteza` | Clasificación de T06. | Transferencia admitida y puerto que falla por E/S sin evidencia. | Ejecuta el caso de uso una vez. | `CORE_TRANSPORT_ERROR`, `UNKNOWN`, sin `retryAt`. Una llamada al puerto. |

## 6. Pruebas de integración automáticas con mocks en memoria

Implementa estos **5 casos de integración** como `*IT`. Integra en el mismo proceso la entrada SOAP, la correlación, el caso de uso, las políticas y la salida HTTP del conector. Usa `MockMvc` con los componentes reales que correspondan y sustituye solo el puerto saliente del core por un doble en memoria. Controla el reloj. Ejecuta la suite sin base de datos, sin abrir puertos, sin servidor HTTP/SOAP ejecutable y sin levantar MockServer ni `core-mock`. Simula el timeout inmediatamente a través del doble. Verifica los elementos XML por QName y valor, y compara bytes cuando corresponda el reenvío transparente.

| Nombre | Descripción | Arrange | Mock que implementa | Act | Assert |
|---|---|---|---|---|---|
| `reenviaTransferenciaYConservaBytesYCorrelacionIT` | T01 de entrada a salida. | Hora habilitada, cupo disponible, XML de T01 y `X-Correlation-Id=demo-transferencia-001`. | Captura ruta, bytes y cabeceras. Devuelve `200`, tipo SOAP y `transferencia_00_res.xml`. | Ejecuta el `POST` SOAP con `MockMvc`. | Un envío monetario. Solicitud y respuesta byte a byte. Acción, tipo de contenido y correlación conservados en los tramos aplicables. |
| `bloqueaPorVentanaSinEnviarAlCoreIT` | T03 con Fault acordado. | Reloj a `2026-12-12T23:30:00-05:00` y XML de T01. | Puerto espía que registra interacciones. | Envía la transferencia por la entrada SOAP. | HTTP `500`, QName y campos de `CORE_NIGHT_WINDOW.soap.xml`, correlación y **cero llamadas al puerto**. |
| `comparteElCupoYRechazaSinUnSegundoEnvioIT` | T04 con cupo consumido por una consulta. | Hora `2026-12-13T10:15:00-05:00`, cupo `1` y XML de consulta y transferencia. | Devuelve `consulta_vacia_res.xml` para la primera invocación y registra llamadas por operación. | Invoca la consulta y luego la transferencia al mismo instante. | Consulta HTTP `200`. Transferencia HTTP `500` con campos de `CORE_TPS_QUOTA_EXCEEDED.soap.xml`. Una consulta y **cero transferencias** en el puerto. |
| `devuelveUnknownTrasTimeoutSinReenvioIT` | T05 con pérdida de respuesta de un envío posible. | Hora habilitada, espera de respuesta de 8 s, XML de T01 y cupo disponible. | Registra el intento de transferencia y devuelve una excepción de timeout de respuesta sin esperar. | Envía la transferencia una sola vez. | HTTP `500`, `CORE_RESPONSE_TIMEOUT`, `UNKNOWN`, sin `retryAt`, misma correlación y **exactamente una invocación monetaria**. |
| `permiteConsultaNocturnaYConservaFaultDelCoreIT` | C01 en admisión y C04 para el reenvío del Fault. | Hora en ventana nocturna y cupo disponible. Usa el XML de consulta con la cabecera de correlación ausente. | Captura la llamada de consulta y devuelve HTTP `500` con `fault_del_core_res.xml`. | Invoca `WS_ConsultaTransferencia` desde `MockMvc`. | Un envío por la ruta de consulta. HTTP `500` y bytes originales del core. El identificador generado coincide en envío y respuesta. |

Estas pruebas cubren el comportamiento del conector dentro del proceso y las interacciones con el doble. Usa las pruebas manuales para observar el timeout de 8 s y el conteo de solicitudes con HTTP real entre `core-connector` y `core-mock`.

## 7. Archivos XML y README para Windows

Detalla en `README.md` la arquitectura, contratos, casos de uso y resultados, requerimientos no funcionales, las dos tablas de pruebas y las instrucciones de PowerShell. Guarda los XML manuales en `examples/WS_Transferencia/` o `examples/WS_ConsultaTransferencia/` según la operación y habilita la lectura de la misma copia en los tests que la usen. Mantén los dos WSDL y los dos Fault adjuntos en `contracts/`. Usa `src/test/resources/` para datos exclusivos de prueba. Valida los ejemplos de solicitud y respuesta de negocio contra el XSD incluido en el WSDL correspondiente.

### XML de ejemplo

`transferencia_req.xml`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:t="urn:bancointernacional:arquetipo:core:transferencia:v1">
  <s:Body>
    <t:WS_Transferencia>
      <t:cuentaOrigen>00001234</t:cuentaOrigen>
      <t:cuentaDestino>00102030</t:cuentaDestino>
      <t:codigoBancoDestino>002</t:codigoBancoDestino>
      <t:importe>125.50</t:importe>
      <t:moneda>USD</t:moneda>
    </t:WS_Transferencia>
  </s:Body>
</s:Envelope>
```

`transferencia_00_res.xml`

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:t="urn:bancointernacional:arquetipo:core:transferencia:v1">
  <s:Body>
    <t:WS_TransferenciaResponse>
      <t:codigoRespuesta>00</t:codigoRespuesta>
      <t:referenciaCore>CORE-000001</t:referenciaCore>
    </t:WS_TransferenciaResponse>
  </s:Body>
</s:Envelope>
```

`transferencia_99_res.xml`

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:t="urn:bancointernacional:arquetipo:core:transferencia:v1">
  <s:Body>
    <t:WS_TransferenciaResponse>
      <t:codigoRespuesta>99</t:codigoRespuesta>
    </t:WS_TransferenciaResponse>
  </s:Body>
</s:Envelope>
```

`consulta_req.xml`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:c="urn:bancointernacional:arquetipo:core:consulta-transferencia:v1">
  <s:Body>
    <c:WS_ConsultaTransferencia>
      <c:cuentaOrigen>00001234</c:cuentaOrigen>
      <c:fecha>2026-12-13</c:fecha>
    </c:WS_ConsultaTransferencia>
  </s:Body>
</s:Envelope>
```

`consulta_con_registro_res.xml`

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:c="urn:bancointernacional:arquetipo:core:consulta-transferencia:v1">
  <s:Body>
    <c:WS_ConsultaTransferenciaResponse>
      <c:transferencias>
        <c:transferencia>
          <c:referenciaCore>CORE-000001</c:referenciaCore>
          <c:cuentaOrigen>00001234</c:cuentaOrigen>
          <c:cuentaDestino>00102030</c:cuentaDestino>
          <c:codigoBancoDestino>002</c:codigoBancoDestino>
          <c:importe>125.50</c:importe>
          <c:moneda>USD</c:moneda>
          <c:fechaHoraEjecucion>2026-12-13T10:15:00-05:00</c:fechaHoraEjecucion>
        </c:transferencia>
      </c:transferencias>
    </c:WS_ConsultaTransferenciaResponse>
  </s:Body>
</s:Envelope>
```

`consulta_vacia_res.xml`

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:c="urn:bancointernacional:arquetipo:core:consulta-transferencia:v1">
  <s:Body>
    <c:WS_ConsultaTransferenciaResponse>
      <c:transferencias/>
    </c:WS_ConsultaTransferenciaResponse>
  </s:Body>
</s:Envelope>
```

`timeout_del_core_res.xml`

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            xmlns:cc="urn:bancointernacional:arquetipo:core-connector:fault:v1">
  <s:Body>
    <s:Fault>
      <faultcode>s:Server</faultcode>
      <faultstring>El core no respondió dentro del tiempo de espera.</faultstring>
      <detail>
        <cc:connectorFault>
          <cc:code>CORE_RESPONSE_TIMEOUT</cc:code>
          <cc:dispatchStatus>UNKNOWN</cc:dispatchStatus>
        </cc:connectorFault>
      </detail>
    </s:Fault>
  </s:Body>
</s:Envelope>
```

Crea `error_de_transporte_res.xml` con la estructura de `timeout_del_core_res.xml`, `faultcode=s:Server`, `code=CORE_TRANSPORT_ERROR`, `dispatchStatus=UNKNOWN` y `faultstring` que indique que el core no entregó una respuesta HTTP. Crea `selector_incompatible_res.xml` con la misma estructura, `faultcode=s:Client`, `code=INVALID_SOAP_OPERATION`, `dispatchStatus=NOT_SENT` y `faultstring` que indique que la operación SOAP no coincide con la ruta o acción. Omite `retryAt` en ambos. Para E02 guarda el texto literal `<s:Envelope` en `xml_truncado_req.xml`. Esa entrada se usa como ejemplo de XML deliberadamente inválido.

`fault_del_core_res.xml` es un ejemplo de respuesta SOAP de origen para C04. En la ejecución real, conserva los bytes que devuelva `core-mock`.

```xml
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
  <s:Body>
    <s:Fault>
      <faultcode>s:Server</faultcode>
      <faultstring>Error técnico al consultar transferencias.</faultstring>
    </s:Fault>
  </s:Body>
</s:Envelope>
```

### Parámetros de la demo

Implementa y documenta los siguientes parámetros locales. Los tamaños de pool, el puerto y el cupo de la tabla son valores de demostración configurables.

| Parámetro | Predeterminado | Unidad o formato | Forma de configurar y ejemplo |
|---|---|---|---|
| `server.address` | `127.0.0.1` | Dirección IPv4 de loopback | `application.yml`. |
| `server.port` | `8081` | Puerto TCP | `--server.port=8081`. |
| `connector.core.base-url` | `http://127.0.0.1:1080` | URL base HTTP | `--connector.core.base-url=http://127.0.0.1:1080`. |
| `connector.core.connect-timeout` | `1s` | Duración positiva | `--connector.core.connect-timeout=1s`. |
| `connector.core.pool-acquire-timeout` | `500ms` | Duración positiva | `--connector.core.pool-acquire-timeout=500ms`. |
| `connector.core.response-timeout` | `8s` | Duración positiva | `--connector.core.response-timeout=8s`. |
| `connector.core.transfer.max-connections` | `4` | Conexiones positivas | `--connector.core.transfer.max-connections=4`. |
| `connector.core.query.max-connections` | `4` | Conexiones positivas | `--connector.core.query.max-connections=4`. |
| `connector.quota.requests-per-second` | `10` | Admisiones por segundo, de `1` a `50` | `--connector.quota.requests-per-second=1` para T04 y C03. |
| `connector.window.zone` | `America/Guayaquil` | Zona IANA | `--connector.window.zone=America/Guayaquil`. |
| `spring.profiles.active` | Perfil predeterminado | Nombre de perfil | `--spring.profiles.active=local` para habilitar el reloj de demostración. |
| `connector.demo.fixed-instant` | Reloj del sistema | Instante UTC ISO 8601, opcional en perfil `local` | `--connector.demo.fixed-instant=2026-12-13T15:15:00Z`. |

Todos los parámetros tienen valor predeterminado o son opcionales. Valida al iniciar las duraciones, tamaños, rango del cupo, URL, zona e instante fijo. Con reloj fijo, el tiempo de ventana y cupo permanece en el instante configurado. Reinicia el conector para recuperar el cupo en esas pruebas. Los timeouts del transporte siguen midiéndose con el reloj real. La hora de Windows permanece independiente del reloj de demostración.

### Compilar, probar y ejecutar

Documenta los comandos desde `core-connector/` en Windows PowerShell. Usa Surefire para `*Test` y Failsafe para `*IT`, con sus fases `integration-test` y `verify`. Vincula `skipUnitTests`, predeterminado `false`, solo al parámetro `skipTests` de Surefire. Verifica que se puedan ejecutar las dos suites juntas y por separado.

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
java -jar .\target\core-connector.jar
```

`spring-boot:run` y `java -jar` son alternativas de arranque. Documenta cómo identificar el estado de disponibilidad, la ubicación de los reportes de pruebas y cómo detener cada proceso con `Ctrl+C`. Indica que las suites automáticas son independientes del simulador y que las pruebas manuales requieren el JAR de `core-mock`.

### Preparación de las pruebas manuales

1. En la primera terminal, desde la raíz del módulo de `core-mock`, arranca una instancia nueva. Usa el instante fijo para que `consulta_req.xml` coincida con la fecha del débito simulado. Para T02, T05 y C04 reemplaza los parámetros del simulador según el caso.

   ```powershell
   java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
   ```

2. En la segunda terminal, desde `core-connector/`, arranca el conector. El reloj base de `2026-12-13T15:15:00Z` equivale a las 10:15 en Guayaquil y está fuera de la ventana. Reinicia el conector con las opciones de cada escenario cuando corresponda.

   ```powershell
   java -jar .\target\core-connector.jar --spring.profiles.active=local --connector.demo.fixed-instant=2026-12-13T15:15:00Z
   ```

3. En la tercera terminal, desde `core-connector/`, carga este bloque. La espera de `curl.exe` deja margen para recibir el Fault tras los 8 s del conector. Cada llamada envía un solo POST.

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

### Ejecución manual por escenario

Parte de procesos recién iniciados con la configuración base para cada caso, salvo donde se indique conservar el estado de la instancia. En el README incluye las líneas completas de arranque para las variantes. Ajusta el puerto del cliente si cambias `server.port`. En todos los casos comprueba el estado HTTP, la correlación y la salida esperada de la sección 3.

**T01 y consulta de verificación.** Usa `SUCCESS`. Envía una transferencia y luego consulta la misma instancia. La transferencia devuelve `00` y la consulta recupera la misma referencia.

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t01'
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-t01-consulta'
```

**C01.** Completa T01, conserva el simulador con el débito y reinicia solo el conector con `--connector.demo.fixed-instant=2026-12-14T04:30:00Z` y perfil `local`. Son las 23:30 del día 13 en Guayaquil. La consulta sigue disponible y recupera el débito del día 13.

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c01'
```

**T02.** Reinicia el simulador con `--scenario=GENERAL_ERROR`, puerto `1080` y el instante base. Ejecuta una transferencia y verifica el HTTP `200` y el código `99` sin referencia.

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t02'
```

**T03.** Inicia `core-mock` en `SUCCESS`. Reinicia el conector con perfil `local` y `--connector.demo.fixed-instant=2026-12-13T04:30:00Z`, que equivale a las 23:30 del día 12. El Fault debe informar la próxima apertura del día 13. Comprueba que el contador de `WS_Transferencia` de `core-mock` se mantiene en cero.

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t03'
```

**T04 y C03.** Arranca con el instante base y agrega `--connector.quota.requests-per-second=1` al conector. La primera consulta consume el cupo. La transferencia y la siguiente consulta reciben el Fault de cuota. La consola del simulador registra una consulta y cero transferencias para toda esta secuencia.

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-cupo-consumido'
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t04'
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c03'
```

**T05.** En la terminal de `core-mock`, inicia el escenario con demora mayor a la espera del conector.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z
```

Arranca el conector con el comando base en horario habilitado y espera de respuesta de 8 s. Ejecuta el POST monetario una sola vez. Aproximadamente a los 8 s debe llegar HTTP `500` con `CORE_RESPONSE_TIMEOUT` y `UNKNOWN`. Consulta en la misma instancia y comprueba HTTP `200` con un débito. En la consola del simulador verifica **una sola invocación a `WS_Transferencia`**, aunque la consulta agregue otra invocación a su propio contador.

```powershell
$tiempo = [Diagnostics.Stopwatch]::StartNew()
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t05'
$tiempo.Stop()
"Segundos hasta el Fault: $($tiempo.Elapsed.TotalSeconds)"
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-t05-consulta'
```

**T06.** Detén `core-mock` y conserva el conector en horario habilitado y con cupo. Verifica el Fault de transporte y la ausencia de `retryAt`.

```powershell
Invoke-ConnectorSoap $rutaT $accionT $xmlT 'demo-t06'
```

**C02 y C04.** Para C02 usa una instancia de `core-mock` en `SUCCESS` sin débitos. Para C04 inicia `core-mock` con `--scenario=SUCCESS --query-error=true`. Invoca la consulta en cada preparación. Verifica lista vacía en C02 y el SOAP Fault original del core en C04.

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c02'
Invoke-ConnectorSoap $rutaC $accionC $xmlC 'demo-c04'
```

**E01 y E02.** Usa `core-mock` en `SUCCESS` y el conector con cupo. Envía la operación incompatible, seguido de los cuatro rechazos de entrada. Verifica los estados de la sección 3 y que el contador de ambas operaciones del simulador se mantiene sin nuevas invocaciones.

```powershell
Invoke-ConnectorSoap $rutaC $accionC $xmlT 'demo-e01'
Invoke-ConnectorSoap '/soap/Inexistente' $accionT $xmlT 'demo-e02-ruta'
curl.exe --include --max-time 12 --request GET "$base$rutaT" --header 'X-Correlation-Id: demo-e02-metodo'
curl.exe --include --max-time 12 --request POST "$base$rutaT" --header 'Content-Type: application/json' --header 'X-Correlation-Id: demo-e02-tipo' --data-binary '{}'
Invoke-ConnectorSoap $rutaT $accionT '.\examples\WS_Transferencia\xml_truncado_req.xml' 'demo-e02-xml'
```

## 8. Entrega y criterios de aceptación

- `core-connector/` contiene el código funcional, el Maven Wrapper, los cuatro contratos sin cambios en sus bytes, los ejemplos XML, las dos suites y el README. El empaquetado genera `target/core-connector.jar` y se verifica su arranque local.
- Las dos operaciones son consumibles con los WSDL adjuntos. Se conserva el XML recibido en solicitudes y respuestas reenviadas, su estado HTTP de origen y el `X-Correlation-Id`. Las respuestas propias usan el contrato técnico descrito.
- T03, T04 y C03 producen **cero envíos para la solicitud rechazada**. T05 produce `UNKNOWN`, una única invocación monetaria y evidencia recuperable mediante una consulta posterior. Las pruebas distinguen las invocaciones a consulta de las monetarias.
- La suite automática cumple los límites de 10 unitarias y 5 de integración, sin puertos ni dependencias ejecutables. El README permite reproducir los escenarios con `curl.exe` y `core-mock` en Windows y explica qué mide cada prueba.
- Ejecuta compilación, empaquetado y las dos suites con Maven Wrapper. Reproduce los recorridos manuales cuando el entorno permita usar Windows y `core-mock`. Reporta comandos ejecutados, número y resultado real de pruebas, ruta del JAR y obstáculos concretos de las comprobaciones pendientes. Limita los cambios a `core-connector/`.
