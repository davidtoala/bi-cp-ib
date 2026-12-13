# Prompt maestro para generar el prompt de implementación de un microservicio

Actúa como arquitecto de integración y APIs para el arquetipo de pagos a proveedores de Banco Internacional. Genera **un único prompt de implementación para Codex**, en Markdown, específico para el microservicio indicado. Escríbelo en español técnico-formal como instrucciones que Codex pueda ejecutar en el repositorio. En esta solicitud tu entregable es el prompt, con nombre `Prompt_Codex_<microservicio>.md`.

## Datos para esta solicitud

Completa `MICROSERVICIO` con uno de estos nombres: `core-connector`, `core-adapter`, `payment-store` o `transfer-executor`. Usa los demás datos cuando se proporcionen.

```text
MICROSERVICIO = {{MICROSERVICIO}}
DIRECTORIO DEL REPOSITORIO O MÓDULO = {{opcional}}
CONTRATOS INTERNOS ACORDADOS ADJUNTOS = {{opcional}}
DECISIONES ADICIONALES PARA ESTE COMPONENTE = {{opcional}}
```

Toma el diagrama actualizado (`image(20261213-164557).png`) como base del alcance de implementación. Usa el caso práctico para las reglas del core y el documento `Arquitectura_Integracion_APIs_Banco_Internacional.docx` para las reglas de negocio aplicables. Para el tramo SOAP, usa `WS_Transferencia.wsdl`, `WS_ConsultaTransferencia.wsdl`, `CORE_NIGHT_WINDOW.soap.xml` y `CORE_TPS_QUOTA_EXCEEDED.soap.xml` cuando estén adjuntos o versionados en el repositorio. Respeta las decisiones expresas de esta solicitud y los contratos internos vigentes. Trata los borradores anteriores como antecedentes.

Cuando falte una definición, distingue entre un dato pendiente y una convención propuesta para la demo. Si falta un contrato interno, incluye una propuesta mínima identificada como tal, con proveedor, consumidor, método, ruta, cabeceras, datos, resultados y errores. Déjala en una sección que se pueda reutilizar como entrada al generar el prompt del otro extremo. Si hay una incompatibilidad entre fuentes, indica qué parte del contrato se debe resolver. Usa nombres de archivos del proyecto como referencia y datos sintéticos en todos los ejemplos.

## Alcance del arquetipo

| Cliente | Destino | Interacción |
|---|---|---|
| `transfer-executor` · API Process | `payment-store` · API System | REST/JSON para reservar la orden, registrar el intento y persistir la evidencia y el resultado. |
| `transfer-executor` · API Process | `core-adapter` · API System | REST/JSON para solicitar la ejecución de una transferencia. |
| `core-adapter` · API System | `core-connector` · API System | SOAP 1.1/XML para ejecutar transferencias y consultar evidencia por cuenta y fecha. |
| `core-connector` · API System | `core-mock` · simulador del core bancario | SOAP 1.1/XML con los WSDL del core simulado. |

`core-mock` es una dependencia de demostración. Simula ejecución exitosa, código general `99` y timeout ambiguo, además de la consulta por cuenta y fecha. En el timeout registra el débito antes de demorar su respuesta y cuenta las solicitudes recibidas, incluidas las repetidas. El README del microservicio indicará cómo usarlo cuando corresponda. Las llamadas con `curl.exe` permiten invocar directamente el microservicio o el simulador que se haya levantado y reproducir el disparo de ejecución con el `paymentId` cuando se pruebe `transfer-executor`.

Limita la implementación al microservicio objetivo y a sus contratos, configuración, pruebas y ejemplos. Aplica las reglas de la fila y de la sección del componente que corresponda. El alcance local de ejecución comprende los cuatro microservicios del diagrama. La conciliación posterior y el envío de notificaciones se representan con evidencia consultable y persistida y, donde aplique, con la escritura de Outbox en `payment-store`.

### Responsabilidades por microservicio

#### `core-connector`

- Centraliza el reenvío SOAP al core simulado. Conserva el estado HTTP y el cuerpo de las respuestas válidas del core, incluidos los Faults de origen y el código `99`. Preserva `SOAPAction`, `Content-Type` y `X-Correlation-Id` según el contrato. Puerto, destino y tiempos de espera son configurables.
- Gestiona pools de conexiones por flujo, monetario y consulta, con tiempos acotados de espera. Configura una espera de respuesta de 8 s para reproducir el timeout de transferencia. Usa un cupo B2B agregado y configurable dentro de los **50 TPS compartidos** por los canales nuevos. Explica el alcance del contador si se implementa en memoria para una sola instancia.
- Aplica la ventana monetaria en `America/Guayaquil`, desde las 23:00 inclusive hasta las 01:30 exclusive. Calcula la reapertura con la fecha calendario correcta. Las consultas pueden continuar sujetas a cupo y disponibilidad.
- Cuando rechace por ventana o por cupo antes de invocar al core, devuelve `CORE_NIGHT_WINDOW` o `CORE_TPS_QUOTA_EXCEEDED` con `dispatchStatus=NOT_SENT` y `retryAt`. En ambos casos hay cero envíos SOAP. Una solicitud monetaria admitida se envía como máximo una vez. Un timeout tras un posible envío conserva la clasificación `UNKNOWN`.

#### `core-adapter`

- Expone dos operaciones REST/JSON internas, ejecución y consulta por cuenta de origen y fecha. Convierte solicitudes a SOAP y respuestas SOAP a JSON. Respeta tipos, orden, namespaces y `SOAPAction` de los WSDL. Los códigos de cuenta y de banco conservan sus ceros a la izquierda y los importes se tratan con precisión decimal.
- Devuelve `EXECUTION_CONFIRMED`, `NOT_SENT`, `NON_EXECUTION_CONFIRMED` o `UNKNOWN` para ejecución, con los datos que sustenten el resultado. Un `00` válido confirma ejecución. Un Fault propio del conector que confirma rechazo previo y cumple su contrato permite `NOT_SENT`. Propaga su motivo y `retryAt`. Una evidencia inequívoca de no ejecución permite `NON_EXECUTION_CONFIRMED`. Los WSDL de prueba contemplan `00` y `99`. El `99`, un timeout o una respuesta sin evidencia concluyente se clasifican como `UNKNOWN`.
- En la consulta devuelve todas las coincidencias disponibles y los motivos técnicos cuando falle. Distingue una consulta exitosa con lista vacía de un fallo de consulta. La evidencia por cuenta y fecha se entrega al consumidor para su interpretación. Cada ejecución solicita como máximo un envío al conector.

#### `payment-store`

- Persiste órdenes y permite consultarlas por `paymentId`. Expone las operaciones que requieren los casos de uso del ejecutor, incluida la reserva, la constancia de posible envío y el registro del resultado. Mantiene el estado y la evidencia como fuente de consulta.
- En una sola operación atómica, reserva una orden en `APPROVED` o en `DEFERRED` cuya fecha y hora mínima ya se cumplieron, la cambia a `PROCESSING` y registra el intento. La reserva debe permitir un único ganador si dos instancias intentan procesar el mismo `paymentId`. Vincula las actualizaciones al intento que obtuvo la reserva y valida las transiciones aceptadas.
- Registra la evidencia de posible envío, el resultado, las fechas de próximo procesamiento, los intentos de conciliación y la evidencia o excepción asociada cuando apliquen. Guarda el cambio de estado y su evento Outbox en la misma transacción cuando corresponda notificar al ERP. Considera como estados notificables los definidos en la arquitectura vigente.
- Identifica el almacenamiento usado al ejecutar el servicio y cómo inicializarlo y preparar órdenes de ejemplo. Si el motor de almacenamiento está pendiente, identifica una propuesta mínima que permita persistir y sostener la reserva y el Outbox transaccional. La cobertura de pruebas con un repositorio simulado se limita a lo que puede verificarse sin ejecutar el motor.

#### `transfer-executor`

- Recibe `paymentId` y pide la reserva a `payment-store`. Continúa solo si obtiene la reserva. Revalida permisos y consentimiento y, al retomar una orden `DEFERRED`, la vigencia de las firmas. Indica de dónde obtiene esos datos para la demo y qué evidencia requiere. Si la autorización funcional es inválida, solicita `BLOCKED` antes de cualquier envío.
- Solicita a `payment-store` registrar la constancia de posible envío y confirma que quedó guardada antes de llamar a `core-adapter`. Después pide a `payment-store` registrar el resultado según la evidencia. Una reentrega, una pérdida de respuesta o un fallo al persistir el resultado deben preservar la protección contra el doble débito.

| Evidencia para `transfer-executor` | Estado que solicita registrar |
|---|---|
| El core confirma la ejecución. | `EXECUTED`. |
| Una condición temporal impide la operación y se confirma que el SOAP no se invocó. | `DEFERRED`, con motivo y fecha y hora mínima de próxima ejecución. |
| El cliente recibe un timeout, código `99` u otro resultado incierto. | `PENDING_RECONCILIATION`. Conserva la evidencia disponible para la consulta posterior y evita reenviar el débito. |
| Hay evidencia inequívoca de que el pago no se ejecutó. | `FAILED`. |
| Los permisos, el consentimiento o las firmas requeridas para retomar la orden son inválidos. | `BLOCKED`, antes de invocar al adaptador. |

## Contenido obligatorio del prompt que devolverás

El prompt generado debe contener las secciones siguientes, con información concreta del microservicio objetivo. Incorpora los nombres efectivos del módulo, los contratos aplicables y la lista de verificación para Codex.

### 1. Objetivo, arquitectura y responsabilidades

- **Arquitectura funcional.** Indica la capacidad, la capa API Process o API System, quién invoca al servicio, qué dependencias consume y qué información o estado le pertenece. Describe la secuencia de cada flujo aplicable, incluyendo el punto de confirmación y las consecuencias de una falla.
- **Arquitectura tecnológica.** Exige **Java 25 LTS, Spring Boot 4.2.0, Apache Maven 3.10.3 con Maven Wrapper, Clean Architecture y DDD**. Define las coordenadas Maven, el paquete raíz, un árbol de directorios y el JAR ejecutable. Conserva las coordenadas vigentes si el módulo ya existe. Pide a Codex verificar en el entorno la distribución del Wrapper y la resolución de dependencias y reportar el resultado real.
- **Capas.** Separa dominio, casos de uso de aplicación y puertos, adaptadores de entrada y salida y configuración. Mantén el dominio en Java puro. Ubica DTO, XML, HTTP, persistencia y framework en los límites correspondientes. Aplica DDD con las entidades, objetos de valor, políticas e invariantes que el servicio realmente necesite. Mantén proporcional el modelo de los adaptadores técnicos.
- **Demo local.** Usa HTTP en loopback y comunicaciones sin autenticación, autorización técnica, HTTPS ni mTLS. Los permisos, el consentimiento y la vigencia de firmas siguen siendo reglas funcionales del flujo de ejecución.
- **Responsabilidades.** Enumera acciones concretas con sus límites de transacción, validación, llamada y persistencia cuando apliquen. Describe las dependencias a través de sus contratos. Para una operación monetaria, define la conducta antes del envío, tras un posible envío y ante una invocación repetida.

### 2. Contratos de entrada y salida

Para cada operación expuesta o consumida identifica proveedor, consumidor, método, ruta o acción SOAP, tipo de contenido, cabeceras, campos obligatorios y opcionales, restricciones, resultado y errores. Incluye los ejemplos concretos que se usarán en el README y los archivos de prueba. Asegura que los campos, sus nombres, los estados y la semántica sean idénticos entre productor y consumidor.

- Para REST usa los contratos vigentes. Trata las propuestas de rutas internas como convenciones de demo hasta que se compartan con el consumidor. Distingue el resultado de negocio del error de API. Por ejemplo, con el contrato de ejecución del adaptador, `UNKNOWN` es un resultado de negocio y se expresa en `outcome`.
- Para SOAP 1.1 usa `text/xml; charset=UTF-8`, las operaciones y `SOAPAction` de los WSDL adjuntos y los elementos calificados según sus XSD. Conserva los contratos fuente y usa su copia canónica. `WS_ConsultaTransferencia` busca por cuenta de origen y día de ejecución en formato `AAAA-MM-DD`. El contrato SOAP conserva sus campos, con la correlación en la cabecera HTTP.
- Define `retryAt` como fecha y hora mínimas ISO 8601 con desplazamiento cuando la política afecte un reintento permitido. El diferimiento requiere evidencia de que el envío se descartó. Una consulta vacía o el código `99` por sí solos son evidencia insuficiente para afirmar `FAILED`.
- Usa direcciones, puertos y timeouts configurables. Cuando exista la cadena monetaria, da al adaptador margen para recibir el resultado del conector y al ejecutor margen para recibir el del adaptador. En la demo el retraso del core simulado supera el tiempo de espera del conector.

### 3. Casos de uso y escenarios

Describe los casos de uso reales del microservicio. Para cada caso y para cada uno de sus escenarios, usa esta estructura.

```text
Caso de uso
  Nombre
  Descripción

  Escenario
    Nombre
    Descripción
    Tipo: positivo o negativo
    Datos de entrada: estado inicial, ruta u operación, cabeceras y cuerpo con ejemplo JSON o XML cuando aplique
    Comportamiento y validaciones: pasos, reglas, ejemplos de valores y efecto en llamadas o persistencia
    Datos de salida: estado HTTP, cabeceras, ejemplo JSON o XML cuando aplique, estado y efectos esperados
```

Incluye las variantes negativas que cambien el resultado, el estado o una llamada externa. Para una operación sin cuerpo indica los parámetros o cabeceras de entrada y la respuesta correspondiente. Identifica los escenarios que se verifican automáticamente y los que se reproducen manualmente. Mantén los ejemplos completos y consistentes con el contrato.

### 4. Requerimientos no funcionales

Usa esta estructura en cada requerimiento.

| Nombre | Descripción | Cómo se implementa |
|---|---|---|
| Nombre del requerimiento | Conducta o restricción verificable | Componente responsable, mecanismo, configuración y comprobación. |

Incluye los requerimientos aplicables de resiliencia, prevención de doble débito, concurrencia, atomicidad, configuración, operabilidad, trazabilidad y manejo de errores. Sustenta cada uno con comportamiento observable. Por ejemplo, en `core-connector` un rechazo previo implica cero solicitudes al core. En `payment-store` dos solicitudes concurrentes de reserva para la misma orden producen un único ganador.

**Trazabilidad común.** Usa `X-Correlation-Id` como cabecera HTTP para REST y SOAP. Reutiliza el identificador válido recibido y genera uno al ingresar si falta. Devuélvelo en respuestas exitosas y de error, propágalo a las dependencias y conserva el mismo valor en la secuencia de ejecución. Si un paso del alcance cruza un límite asíncrono, conserva el identificador como metadato del procesamiento. Mantén `paymentId` y el identificador del intento como datos funcionales distintos. Registra operación, duración, resultado y correlación en logs estructurados sin credenciales, números de cuenta, datos personales ni cuerpos JSON/XML. Limpia el contexto de logging al finalizar cada solicitud.

**Modelo de errores común.** Para errores de API REST usa `application/problem+json` (Problem Details). Incluye estado HTTP, `type`, `title`, `status`, `detail` apto para el consumidor, `reasonCode` estable y `correlationId`. Incluye `instance` y `retryAt` cuando correspondan. Usa mensajes de error sin datos sensibles ni trazas internas. Documenta en una tabla los motivos propios del servicio, sus estados HTTP y un ejemplo. Para los rechazos por ventana y cuota de `core-connector` usa HTTP `500` y un SOAP Fault 1.1 según los XML adjuntos. El `detail/connectorFault` se identifica por el namespace `urn:bancointernacional:arquetipo:core-connector:fault:v1` y contiene `code`, `dispatchStatus` y `retryAt` en esos rechazos. Un rechazo confirmado previo al envío se marca `NOT_SENT`. Un fallo posterior a un posible envío se marca `UNKNOWN`. Mantén los SOAP Fault y las respuestas de negocio del core según su contrato.

### 5. Pruebas unitarias automáticas

Pide a Codex implementar el mínimo de pruebas de mayor valor con JUnit y con dobles cuando apliquen. Límite de **10 casos unitarios efectivos por microservicio**, incluidas las variantes parametrizadas. Prueba las reglas e invariantes de unidades aisladas. Prioriza límites, transiciones, clasificación, mapeos y fallos que puedan provocar duplicados o resultados incorrectos. Usa reloj controlado cuando se evalúen fechas o ventanas. Cada prueba debe corresponder a un escenario o requerimiento del prompt.

Lista las pruebas concretas con esta estructura.

| Nombre de la prueba | Descripción y escenario | Arrange | Act | Assert |
|---|---|---|---|---|
| Nombre concreto | Riesgo o regla verificada | Datos, estado y precondiciones | Método invocado | Resultado y efectos observables. |

### 6. Pruebas de integración automáticas con mocks

Pide a Codex implementar el mínimo de **hasta 5 casos de integración efectivos por microservicio**, incluidas las variantes parametrizadas. Integra los componentes reales relevantes del módulo en el mismo proceso, por ejemplo controlador, caso de uso y mapeadores con `MockMvc`, o adaptadores con un cliente de prueba en memoria. Sustituye las dependencias externas en su límite con mocks o dobles. Para `payment-store`, usa un repositorio o puerto de persistencia simulado. Para HTTP y SOAP, usa un doble en el puerto o un interceptor del cliente que capture y verifique la solicitud en memoria.

Ejecuta la suite sin base de datos, sin listener HTTP/SOAP, sin levantar la aplicación en un puerto y sin levantar MockServer. Verifica el contrato, las llamadas y sus conteos, la propagación de correlación y los efectos observables que cubra el escenario. Reproduce el timeout con el doble de transporte. Describe el alcance de los asserts de persistencia simulada. Las comprobaciones manuales pueden usar el servicio levantado, el simulador del core o mocks de dependencias REST/JSON y SOAP/XML con MockServer **9.4.1**, según lo previsto en el diagrama.

Lista las pruebas concretas con esta estructura.

| Nombre de la prueba | Descripción y escenario | Arrange | Mock que implementa | Act | Assert |
|---|---|---|---|---|---|
| Nombre concreto | Recorrido y riesgo verificado | Configuración, entrada y recursos | Dependencia sustituida, respuesta o fallo simulado y llamadas esperadas | Entrada o caso de uso que se invoca | Respuesta, evidencia, efectos y verificación de interacciones. |

Prioriza los casos por componente. Para `core-connector`, reenvío, rechazos previos y timeout con posible envío. Para `core-adapter`, transformación, outcomes y consulta. Para `payment-store`, reserva, transiciones y solicitud de escritura de Outbox. Para `transfer-executor`, reserva rechazada, invalidación funcional, diferimiento y resultado incierto sin reenvío. Selecciona solo las pruebas necesarias dentro de cada límite y evita cubrir el mismo riesgo con aserciones equivalentes en ambas suites.

### 7. Archivos de ejemplo y README

Instruye a Codex para que incluya en el repositorio los JSON o XML de solicitudes, respuestas y Faults necesarios para las pruebas. Usa `examples/` para los archivos de consumo manual y `src/test/resources/` para datos exclusivos de las pruebas automáticas. Cuando ambas usen el mismo mensaje, habilita su lectura en las pruebas desde la copia en `examples/`. Alinea los datos con los contratos. Mantén las cuentas y referencias sintéticas y documenta la ruta exacta de cada archivo.

Pide un `README.md` en la raíz del módulo con lo siguiente.

1. Arquitectura funcional y tecnológica, responsabilidades y dependencias. Incluye los casos de uso, escenarios, ejemplos, requerimientos no funcionales y las tablas de pruebas unitarias e integración con Arrange, Act, Assert y el mock cuando aplique. Mantén las estructuras y los datos definidos en las secciones anteriores.
2. Tabla de parámetros con nombre, forma de configurar, valor predeterminado, unidad o formato, carácter obligatorio y ejemplo. Incluye los parámetros del servicio y de sus dependencias, como puerto, URL, timeouts, zona horaria, cupo o persistencia, según apliquen. Describe los requisitos previos, los datos iniciales, el orden de arranque local y cómo detener los procesos.
3. Comandos de Windows PowerShell para compilar, empaquetar, ejecutar unitarias, ejecutar integración en forma independiente, verificar todo y levantar el microservicio. Configura Maven Surefire para `*Test` y Maven Failsafe para `*IT`. Define `skipUnitTests` con valor predeterminado `false` y vincúlalo al parámetro `skipTests` solo de Surefire. Ajusta el README a los comandos comprobados en el módulo.

   ```powershell
   java -version
   .\mvnw.cmd -version
   .\mvnw.cmd clean compile
   .\mvnw.cmd clean package
   .\mvnw.cmd test
   .\mvnw.cmd verify '-DskipUnitTests=true'
   .\mvnw.cmd clean verify
   .\mvnw.cmd spring-boot:run
   ```

   Indica el nombre y la ruta efectivos del JAR y el comando `java -jar` para una segunda forma de arranque. Documenta cómo reproducirlo desde el directorio correcto del repositorio.

4. **Pruebas manuales de integración con `curl.exe`.** Para cada escenario expuesto por HTTP que corresponda al servicio, documenta la preparación, el servicio o mock que debe estar levantado, cómo configurar el escenario de la dependencia, la URL, método y cabeceras, el archivo JSON o XML, el comando PowerShell completo y el resultado esperado. Incluye `X-Correlation-Id` y `SOAPAction` cuando aplique. Usa `--include` para mostrar el estado y `--data-binary` para enviar el archivo. Indica cómo comprobar el estado de la orden, la evidencia o el conteo de invocaciones cuando formen parte del resultado. Si el disparo devuelve aceptación, muestra la consulta o el paso que permite verificar el resultado final.

### 8. Entregables y criterios de aceptación

Pide a Codex entregar el código del módulo, configuración, Maven Wrapper, JAR ejecutable, pruebas, ejemplos y README. Requiere una comprobación con criterios concretos para el microservicio seleccionado.

- El módulo compila y empaqueta con las versiones estipuladas. Las suites son ejecutables por separado y juntas, respetan los límites de 10 y 5, y la suite de integración funciona con dobles en el mismo proceso.
- Los contratos del proveedor y del consumidor coinciden. Los ejemplos corresponden a los archivos entregados. El mismo `X-Correlation-Id` puede seguirse desde la entrada hasta la respuesta y las llamadas salientes sin exponer datos sensibles.
- Los casos críticos del módulo producen los estados, resultados o conteos acordados. Los recorridos monetarios conservan la certeza de envío y evitan duplicados ante rechazo previo, timeout o repetición según el rol del servicio.
- El README permite levantar el módulo en Windows y reproducir los casos manuales con la configuración y los mocks descritos. Codex reporta los comandos ejecutados, los resultados reales, la ruta del JAR y cualquier validación que haya quedado pendiente con su motivo.
