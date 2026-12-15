# Implementar `core-mock`

Crea `core-mock/` desde cero en la raíz del repositorio. `core-connector/` y `core-adapter/` ya están implementados. El consumidor directo del simulador es `core-connector`. La cadena de integración que debes comprobar es `core-adapter → core-connector → core-mock`. Entrega un proyecto Java con **MockServer 9.4.1 embebido**, JAR ejecutable, ejemplos XML y README para Windows PowerShell.

Limita todas las escrituras en el repositorio a `core-mock/`, incluidos el código, el POM, el Maven Wrapper, los ejemplos, el README y las salidas de compilación o ejecución. Revisa en modo lectura `core-connector/`, `core-adapter/` y los archivos de la raíz. Compila únicamente el proyecto nuevo con su propio POM y Wrapper. Al terminar, reporta los cambios imprescindibles identificados en los módulos existentes según la sección 6.

## 1. Alcance y contratos SOAP

Usa los WSDL canónicos desde `core-connector/contracts/core/`. Desde `core-mock/` la ruta es `../core-connector/contracts/core/`. Las copias adjuntas corresponden a `WS_Transferencia.wsdl` y `WS_ConsultaTransferencia.wsdl`. Usa esos contratos para las operaciones, tipos, orden y namespaces. Si el JAR requiere los WSDL para validar con sus XSD, incorpóralos durante el build desde la ruta canónica.

| WSDL | Método y ruta | `SOAPAction` |
|---|---|---|
| `WS_Transferencia.wsdl` | `POST /soap/WS_Transferencia` | `urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia` |
| `WS_ConsultaTransferencia.wsdl` | `POST /soap/WS_ConsultaTransferencia` | `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia` |

Usa SOAP 1.1 y `Content-Type: text/xml; charset=UTF-8`. Reconoce la operación por ruta, `SOAPAction` y nombre calificado del elemento del `Body`, con independencia del prefijo XML. Admite `SOAPAction` con o sin comillas. Valida los datos contractuales antes de registrar un débito. Deshabilita el acceso a DTD, entidades externas y recursos externos al procesar XML. Conserva cuentas y código de banco como texto, maneja importes con `BigDecimal` y usa USD conforme al WSDL.

El simulador implementa las dos operaciones del cuadro. La ventana nocturna y la cuota B2B se aplican en `core-connector`. El contador de `core-mock` permite comprobar que un rechazo previo en el conector produce cero envíos al core.

## 2. Proyecto ejecutable y configuración

Usa Java 25 LTS, Maven Wrapper para Windows y un `pom.xml` propio. Usa `ec.com.bancointernacional:core-mock:1.0-SNAPSHOT`, el paquete `ec.com.bancointernacional.coremock` y `CoreMockMain` como punto de entrada. Empaqueta MockServer y las dependencias de ejecución en `target/core-mock.jar`, con un manifiesto que permita `java -jar`.

Comprueba que se resuelva **MockServer 9.4.1** y que el JDK y el Maven Wrapper puedan compilar el proyecto. Si hay un fallo de resolución, reporta la coordenada o distribución afectada y el error observado. Mantén la implementación en una clase de arranque, manejadores para las dos operaciones y el estado en memoria que necesitan los escenarios.

```text
core-mock/
├── pom.xml
├── mvnw.cmd
├── .mvn/wrapper/
├── src/main/java/
├── examples/
│   ├── WS_Transferencia/
│   └── WS_ConsultaTransferencia/
└── README.md
```

Escucha en `127.0.0.1` sobre HTTP. Usa argumentos `--opcion=valor`.

| Parámetro | Predeterminado | Uso |
|---|---|---|
| `--port` | `1080` | Puerto TCP del simulador. |
| `--scenario` | `SUCCESS` | `SUCCESS`, `GENERAL_ERROR` o `AMBIGUOUS_TIMEOUT` para transferencia. |
| `--delay-ms` | `15000` | Demora positiva de la respuesta en `AMBIGUOUS_TIMEOUT`. |
| `--fixed-instant` | Reloj del sistema | Instante UTC ISO 8601 opcional. Permite reproducir un día de consulta conocido. |
| `--query-error` | `false` | Con `true`, una consulta válida devuelve un SOAP Fault `Server`. |

Valida los parámetros al arrancar. Muestra la URL y el escenario cuando el simulador esté listo. Mantén el proceso en primer plano y libera el puerto al detenerlo.

Cuenta **cada solicitud `POST` recibida en `/soap/WS_Transferencia`**, incluidas las repetidas. Usa un contador separado para las consultas. En `SUCCESS` y `AMBIGUOUS_TIMEOUT`, cada solicitud válida registra un débito independiente con una referencia única dentro de la instancia. Mantén el registro en memoria y permite consultarlo mientras una respuesta de transferencia sigue demorada. Al reiniciar, comienza con contadores y registro vacíos.

Registra operación, contador, resultado y `X-Correlation-Id` cuando llegue en la petición. Devuelve esa misma cabecera en la respuesta. Excluye cuentas, cuerpos SOAP y demás datos sensibles de los logs del simulador y del servidor embebido.

## 3. Escenarios soportados

Las entradas y salidas SOAP usan el tipo de contenido y las acciones de la sección 1. Los cuerpos de ejemplo se identifican en la sección 4. Para cada escenario empieza con una instancia nueva, salvo cuando se deba conservar un débito para consultarlo.

### E01 · `SUCCESS`

- **Nombre** Ejecución exitosa.
- **Descripción** El core simulado registra un débito y confirma la transferencia.
- **Tipo** Positivo.
- **Datos de entrada** Instancia en `SUCCESS`, `POST /soap/WS_Transferencia`, `SOAPAction` de transferencia, `Content-Type` SOAP y `examples/WS_Transferencia/transferencia_req.xml`.
- **Comportamiento y validaciones** Valida la solicitud, incrementa el contador de transferencias y registra el débito con una referencia propia antes de responder.
- **Datos de salida** HTTP `200` SOAP, `codigoRespuesta=00` y `referenciaCore`. Usa `examples/WS_Transferencia/transferencia_00_res.xml` como ejemplo. La consulta de la misma cuenta y fecha devuelve la referencia registrada.

### E02 · `GENERAL_ERROR`

- **Nombre** Error genérico del core.
- **Descripción** El core simulado devuelve el código de negocio `99`.
- **Tipo** Negativo.
- **Datos de entrada** Instancia en `GENERAL_ERROR`, `POST /soap/WS_Transferencia`, cabeceras de transferencia y `examples/WS_Transferencia/transferencia_req.xml`.
- **Comportamiento y validaciones** Valida la solicitud y cuenta su recepción. Conserva el registro de débitos previo.
- **Datos de salida** HTTP `200` SOAP, `codigoRespuesta=99`, sin `referenciaCore`, según `examples/WS_Transferencia/transferencia_99_res.xml`. El contador aumenta en uno. El código `99` deja incierto el resultado para los consumidores de la integración.

### E03 · `AMBIGUOUS_TIMEOUT`

- **Nombre** Timeout ambiguo con débito consultable.
- **Descripción** El cliente agota su espera tras una transferencia que el simulador ya registró.
- **Tipo** Negativo.
- **Datos de entrada** Instancia nueva en `AMBIGUOUS_TIMEOUT` con `--delay-ms=15000`, `POST /soap/WS_Transferencia`, sus cabeceras SOAP y `examples/WS_Transferencia/transferencia_req.xml`.
- **Comportamiento y validaciones** Cuenta la solicitud, valida el XML, asigna referencia y registra el débito **antes de programar la demora**. Usa la demora de respuesta de MockServer y permite consultas concurrentes. Conserva el débito aunque el cliente cierre la conexión.
- **Datos de salida** Transcurrida la demora, el simulador puede entregar HTTP `200` SOAP con `00` y `referenciaCore` si el cliente sigue conectado. El conector configurado a `8s` agota su espera y devuelve `CORE_RESPONSE_TIMEOUT` con `dispatchStatus=UNKNOWN`. La consulta posterior a la **misma instancia** devuelve el débito, con **una sola invocación a `WS_Transferencia`**.

### C01 · Consulta con coincidencias

- **Nombre** Recuperar transferencias registradas.
- **Descripción** El cliente consulta los débitos de una cuenta de origen y un día.
- **Tipo** Positivo.
- **Datos de entrada** Instancia con uno o más débitos registrados. `POST /soap/WS_ConsultaTransferencia`, `SOAPAction` de consulta, `Content-Type` SOAP y `examples/WS_ConsultaTransferencia/consulta_req.xml` con cuenta `00001234` y fecha `2026-12-13`.
- **Comportamiento y validaciones** Valida la cuenta y la fecha. Filtra por cuenta de origen y día calendario de ejecución en `America/Guayaquil`. Devuelve todas las coincidencias con los campos del WSDL, incluyendo la fecha y hora con su desplazamiento.
- **Datos de salida** HTTP `200` SOAP con las transferencias que coinciden. Usa `examples/WS_ConsultaTransferencia/consulta_con_registros_res.xml` como ejemplo. El contador de transferencias queda con el valor que tenía antes de consultar.

### C02 · Consulta sin coincidencias

- **Nombre** Recuperar una lista vacía.
- **Descripción** La búsqueda válida no encuentra débitos para la cuenta y fecha solicitadas.
- **Tipo** Positivo.
- **Datos de entrada** Instancia recién iniciada, `POST /soap/WS_ConsultaTransferencia`, cabeceras de consulta y `examples/WS_ConsultaTransferencia/consulta_req.xml`.
- **Comportamiento y validaciones** Aplica el mismo filtro de C01 sobre el registro vacío.
- **Datos de salida** HTTP `200` SOAP con `transferencias` vacío, según `examples/WS_ConsultaTransferencia/consulta_vacia_res.xml`.

### C03 · Fallo técnico de consulta

- **Nombre** SOAP Fault del core al consultar.
- **Descripción** La consulta válida encuentra una falla técnica simulada.
- **Tipo** Negativo.
- **Datos de entrada** Instancia con `--query-error=true`, `POST /soap/WS_ConsultaTransferencia`, cabeceras de consulta y `examples/WS_ConsultaTransferencia/consulta_req.xml`.
- **Comportamiento y validaciones** Valida la operación de consulta y aplica el fallo configurado. Conserva el registro de débitos y el contador monetario.
- **Datos de salida** HTTP `500` con un SOAP Fault `Server` propio del core simulado, según `examples/WS_ConsultaTransferencia/fault_del_core_res.xml`. El conector reenvía ese Fault. En la cadena con el adaptador, la consulta se reporta como `502 CORE_SOAP_FAULT`.

## 4. Archivos XML de ejemplo

Genera estos archivos en las rutas indicadas y úsalos como referencia para los comandos del README. Los valores son sintéticos. Verifica los elementos de negocio de los ejemplos contra los XSD de los WSDL canónicos. Las referencias de respuesta son ilustrativas. La ejecución real genera referencias y la consulta serializa el registro efectivo.

### `examples/WS_Transferencia/transferencia_req.xml`

```xml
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

### `examples/WS_ConsultaTransferencia/consulta_req.xml`

```xml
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

### `examples/WS_Transferencia/transferencia_00_res.xml`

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

### `examples/WS_Transferencia/transferencia_99_res.xml`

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

### `examples/WS_ConsultaTransferencia/consulta_con_registros_res.xml`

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

### `examples/WS_ConsultaTransferencia/consulta_vacia_res.xml`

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

### `examples/WS_ConsultaTransferencia/fault_del_core_res.xml`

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

## 5. README para Windows PowerShell

Incluye los requisitos, la ubicación canónica de los WSDL, los argumentos de arranque, las fichas de escenarios y cómo contrastar las respuestas con los XML de ejemplo. La comprobación del mock es manual. Explica cómo observar los contadores y cómo conservar o reiniciar el registro entre pruebas.

### Compilar, arrancar y detener

Desde `core-mock/` en PowerShell.

```powershell
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd clean package
Get-Item .\target\core-mock.jar
```

Presenta los arranques siguientes como opciones para el mismo puerto. Ejecuta uno por vez y espera el mensaje de disponibilidad. Detén la instancia con `Ctrl+C` antes de cambiar el escenario. El instante fijo corresponde a las 10:15 del 13 de diciembre en Guayaquil y coincide con la fecha de `consulta_req.xml`.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
java -jar .\target\core-mock.jar --port=1080 --scenario=GENERAL_ERROR --fixed-instant=2026-12-13T15:15:00Z
java -jar .\target\core-mock.jar --port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --query-error=true --fixed-instant=2026-12-13T15:15:00Z
```

### Peticiones manuales

Usa otra terminal PowerShell en `core-mock/`. Copia este bloque con los nombres de archivo efectivos. `curl.exe --include` muestra el estado y las cabeceras, además del cuerpo.

```powershell
$base = 'http://127.0.0.1:1080'
$rutaT = '/soap/WS_Transferencia'
$rutaC = '/soap/WS_ConsultaTransferencia'
$accionT = 'urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia'
$accionC = 'urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia'
$xmlT = '.\examples\WS_Transferencia\transferencia_req.xml'
$xmlC = '.\examples\WS_ConsultaTransferencia\consulta_req.xml'

function Invoke-CoreSoap {
    param([string]$Ruta, [string]$Accion, [string]$Archivo, [string]$Id, [int]$Espera = 20)

    curl.exe --silent --show-error --include --retry 0 --max-time $Espera `
        --request POST "$base$Ruta" `
        --header 'Content-Type: text/xml; charset=UTF-8' `
        --header "SOAPAction: $Accion" `
        --header "X-Correlation-Id: $Id" `
        --data-binary "@$Archivo"
    $script:salidaCurl = $LASTEXITCODE
}
```

| Escenario | Preparación y petición | Comprobación |
|---|---|---|
| E01 y C01 | En `SUCCESS`, usa `Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e01'` y luego `Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-c01'`. | La ejecución devuelve `00`. La consulta recupera la misma referencia con los datos de la solicitud. |
| E02 | En `GENERAL_ERROR`, usa `Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e02'`. | HTTP `200`, código `99` y una solicitud de transferencia contabilizada. |
| C02 | En una instancia nueva en `SUCCESS`, usa `Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-c02'` antes de transferir. | HTTP `200` con `transferencias` vacío. |
| C03 | Arranca con `--query-error=true` y usa `Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-c03'`. | HTTP `500` con el SOAP Fault `Server` del core. |

Para **E03 directo al mock**, usa la instancia nueva de `AMBIGUOUS_TIMEOUT`. Configura `curl.exe` con espera de `8s` y ejecuta una sola transferencia. Consulta sin reiniciar.

```powershell
Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e03-directo' 8
"Código de salida curl.exe: $salidaCurl"
Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-e03-consulta'
```

Comprueba que el primer `curl.exe` termine por timeout con código `28` y que la consulta recupere un débito. El contador de transferencia debe mostrar uno. Para comprobar que se contabilizan las repeticiones, en una instancia de `SUCCESS` se pueden enviar dos solicitudes iguales deliberadamente y observar dos referencias y dos invocaciones. Mantén ese experimento separado de E03.

### Comprobar E03 en la cadena existente

Arranca una instancia nueva en `AMBIGUOUS_TIMEOUT`. Si los JAR de los consumidores ya están disponibles, levántalos desde terminales en `core-mock/` y configura sus destinos y tiempos de espera mediante las opciones de arranque existentes. Confirma los nombres de archivo y las propiedades con la implementación local. Con la configuración acordada, ejecuta el conector con espera de `8s` y un instante habilitado para transferir.

```powershell
java -jar ..\core-connector\target\core-connector.jar `
    --server.port=8081 `
    --spring.profiles.active=local `
    --connector.demo.fixed-instant=2026-12-13T15:15:00Z `
    --connector.core.base-url=http://127.0.0.1:1080 `
    --connector.core.response-timeout=8s
```

Desde la terminal de peticiones usa la base del conector y deja que `curl.exe` espere su respuesta.

```powershell
$base = 'http://127.0.0.1:8081'
Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e03-conector'
Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-e03-consulta'
```

Espera HTTP `500` con `CORE_RESPONSE_TIMEOUT` y `dispatchStatus=UNKNOWN` para la transferencia. La consulta devuelve HTTP `200` con el débito y el contador de `WS_Transferencia` del mock permanece en uno.

Para comprobar el recorrido desde `core-adapter`, inicia otra instancia del mock en `AMBIGUOUS_TIMEOUT`, conserva el conector con espera de `8s` y arranca el adaptador con espera de `12s`.

```powershell
java -jar ..\core-adapter\target\core-adapter.jar `
    --server.port=8082 `
    --adapter.connector.base-url=http://127.0.0.1:8081 `
    --adapter.connector.response-timeout=12s
```

Usa los ejemplos vigentes del adaptador para enviar una sola vez `POST /internal/v1/transfers`. Espera HTTP `504` con `CORE_RESPONSE_TIMEOUT` y `outcome=UNKNOWN`. Luego ejecuta `GET /internal/v1/transfers` por cuenta de origen y fecha. Conserva la misma instancia del mock entre la ejecución y la consulta. Verifica que el GET recupere el débito registrado y que el contador de transferencias siga en uno.

Si falta un JAR o el arranque requiere generar archivos fuera de `core-mock/`, revisa los fuentes, contratos, configuración y pruebas existentes en modo lectura. Reporta qué comprobación ejecutable quedó pendiente y la causa concreta.

## 6. Verificación del arquetipo y reporte de cambios necesarios

Una vez implementado `core-mock/`, revisa la implementación, sus contratos y su configuración efectiva. El arquetipo debe permitir ejecutar la iniciación de un pago de punta a punta contra el simulador de `WS_Transferencia`, incluido el timeout ambiguo, y servir de plantilla para construir otra API.

- Identifica el punto de entrada real de iniciación y cómo consulta el aliado el estado del pago. Cuando estén disponibles los artefactos, comprueba el recorrido exitoso y el timeout. Verifica que el timeout se clasifique como incierto, que la consulta recupere la evidencia disponible y que se evite un débito duplicado. La comprobación del caso E03 usa el contador del mock y exige una sola invocación a `WS_Transferencia`.
- Revisa la separación entre contrato, dominio y adaptación al SOAP legado. Verifica el modelo de errores, la distinción entre `NOT_SENT` y `UNKNOWN`, la propagación del mismo `X-Correlation-Id` en cada recorrido y la exclusión de datos sensibles de los logs.
- Revisa las pruebas automatizadas existentes de los escenarios críticos, incluido el timeout ambiguo, y el README de ejecución y reutilización como plantilla. La validación propia de `core-mock` se mantiene manual.

Si solo puedes demostrar la cadena interna, indica hasta dónde llega la verificación y qué falta confirmar para la iniciación y la consulta de estado desde el aliado. Distingue las brechas de otros componentes de los cambios que corresponden a `core-connector` o `core-adapter`.

Incluye la siguiente tabla en tu respuesta final. Registra una fila por cada cambio estrictamente necesario que hayas comprobado en `core-connector` o `core-adapter`. Usa IDs `CC-01`, `CA-01` y consecutivos por proyecto. En la descripción, indica el archivo o comportamiento observado y el ajuste mínimo requerido. Describe la consecuencia concreta en el flujo o en la demostración si se omite el cambio. Las opciones de arranque que ya existen se documentan como parte de la ejecución. Informa las verificaciones pendientes aparte y usa la tabla para los cambios respaldados por evidencia. Si no identificas ninguno, indícalo debajo de la tabla.

| Proyecto | ID del cambio | Nombre del cambio | Descripción del cambio | Criticidad del cambio | Detalle del impacto de no realizar el cambio |
|---|---|---|---|---|---|

Usa `Alto` si el cambio desbloquea la iniciación o la consulta del estado, o evita un débito duplicado o un resultado incorrecto. Usa `Medio` si cubre un requisito técnico obligatorio cuya ausencia no impide el flujo. Usa `Bajo` para ajustes indispensables de documentación u operación que no afectan el resultado del pago.

## 7. Entrega y aceptación

- El módulo incluye `pom.xml`, Maven Wrapper, código Java, los XML de solicitud y respuesta en `examples/`, y `README.md` en la raíz. `clean package` genera `target/core-mock.jar`.
- El mock respeta el WSDL de cada operación y arranca en el puerto configurado. `Ctrl+C` libera el puerto.
- Las demostraciones manuales reproducen los seis escenarios. En E03 el débito se puede consultar después del timeout y el contador confirma una sola invocación monetaria.
- Reporta el comando de empaquetado, la ruta del JAR y los resultados observados de las comprobaciones manuales que permita el entorno. Incluye la tabla de cambios de la sección 6 y las verificaciones que queden pendientes con su causa.
- Compara el estado inicial y final del repositorio. Confirma que todos los cambios de esta tarea estén dentro de la nueva carpeta `core-mock/` y que se hayan respetado los cambios previos del usuario.
