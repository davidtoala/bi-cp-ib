# core-mock

Simulador local del core bancario para la cadena `core-adapter → core-connector → core-mock`. Expone dos operaciones SOAP 1.1 sobre HTTP en `127.0.0.1` con `Content-Type: text/xml; charset=UTF-8`. El build empaqueta los WSDL canónicos desde `../core-connector/contracts/core/` y el simulador valida los datos con sus XSD.

| Operación | Ruta | `SOAPAction` |
|---|---|---|
| [Transferencia](../core-connector/contracts/core/WS_Transferencia.wsdl) | `POST /soap/WS_Transferencia` | `urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia` |
| [Consulta](../core-connector/contracts/core/WS_ConsultaTransferencia.wsdl) | `POST /soap/WS_ConsultaTransferencia` | `urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia` |

## Compilar y arrancar en Windows PowerShell

Usa Java 25 LTS, `curl.exe` y el Maven Wrapper incluido. La descarga inicial de Maven 3.10.3 y de las dependencias requiere acceso a Maven Central. El JAR contiene MockServer 9.4.1. Ejecuta los comandos desde `core-mock/`. [Artefactos de MockServer en Maven Central](https://www.mock-server.com/where/maven_central.html)

```powershell
java -version
curl.exe --version
.\mvnw.cmd -version
.\mvnw.cmd clean package
Get-Item .\target\core-mock.jar
```

| Argumento | Predeterminado | Uso |
|---|---|---|
| `--port` | `1080` | Puerto TCP entre `1` y `65535`. |
| `--scenario` | `SUCCESS` | `SUCCESS`, `GENERAL_ERROR` o `AMBIGUOUS_TIMEOUT`. |
| `--delay-ms` | `15000` | Demora positiva en milisegundos que aplica `AMBIGUOUS_TIMEOUT`. |
| `--fixed-instant` | Reloj del sistema | Instante ISO 8601 en UTC. `2026-12-13T15:15:00Z` corresponde a las 10:15 en Guayaquil y coincide con el día de `consulta.xml`. |
| `--query-error` | `false` | `true` devuelve un SOAP Fault `Server` para toda consulta válida. |

Elige un arranque y espera `core-mock listo`. Detén la instancia con `Ctrl+C` para liberar el puerto antes de iniciar otra.

```powershell
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --fixed-instant=2026-12-13T15:15:00Z
java -jar .\target\core-mock.jar --port=1080 --scenario=GENERAL_ERROR --fixed-instant=2026-12-13T15:15:00Z
java -jar .\target\core-mock.jar --port=1080 --scenario=AMBIGUOUS_TIMEOUT --delay-ms=15000 --fixed-instant=2026-12-13T15:15:00Z
java -jar .\target\core-mock.jar --port=1080 --scenario=SUCCESS --query-error=true --fixed-instant=2026-12-13T15:15:00Z
```

La consola muestra ambos contadores en cero al arrancar y registra `operacion`, `contador`, `resultado` y `correlacion` por petición a las rutas SOAP. Cada `POST` de transferencia cuenta, incluidas las repeticiones y las peticiones inválidas. Para contar los envíos monetarios, busca las líneas con `operacion=WS_Transferencia`. `WS_ConsultaTransferencia` tiene su propio contador. El mock devuelve `X-Correlation-Id` cuando lo recibe.

El registro de débitos y los contadores viven en la instancia. Conserva el proceso entre la transferencia y su consulta. Reinícialo para empezar con el registro vacío y los contadores en cero.

## Peticiones directas al simulador

En otra terminal PowerShell dentro de `core-mock/`, carga el bloque. `--include` muestra el estado HTTP y las cabeceras junto con el cuerpo. Para comparar con los ejemplos, comprueba los nombres calificados y los valores del `Body`. Los prefijos pueden variar y la instancia genera las referencias. [Ejemplos SOAP por operación](examples/README.md)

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
| E01 · Ejecución exitosa | En una instancia nueva `SUCCESS`, ejecuta `Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e01'`. | HTTP `200`, código `00` y referencia del débito. El contador monetario llega a uno. [Respuesta de ejemplo](examples/WS_Transferencia/transferencia_00_res.xml) |
| E02 · Error general | En una instancia nueva `GENERAL_ERROR`, ejecuta `Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e02'`. | HTTP `200`, código `99` y referencia ausente. El contador monetario llega a uno. Una consulta devuelve la lista vacía. [Respuesta de ejemplo](examples/WS_Transferencia/transferencia_99_res.xml) |
| E03 · Timeout ambiguo | En una instancia nueva `AMBIGUOUS_TIMEOUT`, ejecuta la secuencia de abajo. | La transferencia vence a los 8 s. La consulta recupera el débito de esa única invocación durante la demora de 15 s. [Respuesta si el cliente sigue conectado](examples/WS_Transferencia/transferencia_00_res.xml) |
| C01 · Consulta con coincidencias | Conserva la instancia de E01 y ejecuta `Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-c01'`. | HTTP `200` con la referencia registrada, la cuenta de origen, los demás datos de la solicitud y el desplazamiento `-05:00`. El contador monetario sigue en uno. [Respuesta de ejemplo](examples/WS_ConsultaTransferencia/consulta_con_registros_res.xml) |
| C02 · Consulta sin coincidencias | En una instancia nueva `SUCCESS`, ejecuta `Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-c02'` antes de transferir. | HTTP `200` con `transferencias` vacío. El contador monetario sigue en cero. [Respuesta de ejemplo](examples/WS_ConsultaTransferencia/consulta_vacia_res.xml) |
| C03 · Error técnico de consulta | Arranca con `--query-error=true` y ejecuta `Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-c03'`. | HTTP `500` con SOAP Fault `Server` del core. El contador monetario sigue en cero. [Respuesta de ejemplo](examples/WS_ConsultaTransferencia/fault_del_core_res.xml) |

### E03 directo

Envía una sola transferencia. Consulta inmediatamente en la misma instancia tras el código de salida `28` de `curl.exe`. En consola comprueba `contador=1` para `WS_Transferencia` y `contador=1` para `WS_ConsultaTransferencia`. La fecha de consulta se evalúa en `America/Guayaquil`.

```powershell
Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e03-directo' 8
"Código de salida curl.exe: $salidaCurl"
Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-e03-consulta'
```

Para comprobar las repeticiones, usa otra instancia en `SUCCESS`, envía dos `POST` iguales y consulta la cuenta y el día del XML. Debes obtener dos débitos con referencias distintas y `contador=2` en la última línea de transferencia.

## Verificar el recorrido interno

Usa los JAR ya empaquetados de `core-connector` y `core-adapter` y ejecuta estos arranques desde `core-mock/`, en terminales separadas. Espera los mensajes `Started CoreConnectorApplication` y `Started CoreAdapterApplication` antes de enviar peticiones. Conserva las rutas y acciones del bloque anterior. Si cambias un puerto, actualiza también la URL del consumidor directo.

### Conector SOAP

Inicia el mock con `AMBIGUOUS_TIMEOUT`. Arranca el conector con el perfil `local`, un instante dentro del horario hábil y espera de `8s`.

```powershell
java -jar ..\core-connector\target\core-connector.jar `
    --server.port=8081 `
    --spring.profiles.active=local `
    --connector.demo.fixed-instant=2026-12-13T15:15:00Z `
    --connector.core.base-url=http://127.0.0.1:1080 `
    --connector.core.response-timeout=8s
```

```powershell
$base = 'http://127.0.0.1:8081'
Invoke-CoreSoap $rutaT $accionT $xmlT 'demo-e03-conector'
Invoke-CoreSoap $rutaC $accionC $xmlC 'demo-e03-conector-consulta'
```

Espera HTTP `500` con `CORE_RESPONSE_TIMEOUT` y `dispatchStatus=UNKNOWN`. La consulta devuelve HTTP `200` con el débito. Comprueba una sola línea de transferencia en el mock y la correlación de cada petición en su respuesta y en los procesos.

### Adaptador REST

Reinicia solo el mock en `AMBIGUOUS_TIMEOUT` para que el contador monetario vuelva a cero. Deja el conector con espera de `8s` y arranca el adaptador con espera de `12s`.

```powershell
java -jar ..\core-adapter\target\core-adapter.jar `
    --server.port=8082 `
    --adapter.connector.base-url=http://127.0.0.1:8081 `
    --adapter.connector.response-timeout=12s
```

Desde la terminal de peticiones usa el ejemplo JSON vigente del adaptador. Envía el POST una sola vez y ejecuta el GET con la misma instancia del mock. [Ejemplo JSON](../core-adapter/examples/executeTransfer/transferencia_interbancaria_req.json)

```powershell
$url = 'http://127.0.0.1:8082/internal/v1/transfers'
$json = '..\core-adapter\examples\executeTransfer\transferencia_interbancaria_req.json'
curl.exe --silent --show-error --include --retry 0 --max-time 20 `
    --request POST "$url" `
    --header 'Content-Type: application/json' `
    --header 'X-Correlation-Id: demo-e03-adaptador' `
    --data-binary "@$json"
curl.exe --silent --show-error --include --retry 0 --max-time 20 `
    --get "$url" `
    --header 'X-Correlation-Id: demo-e03-adaptador-consulta' `
    --data-urlencode 'sourceAccount=00001234' `
    --data-urlencode 'date=2026-12-13'
```

Espera HTTP `504` con `reasonCode=CORE_RESPONSE_TIMEOUT` y `outcome=UNKNOWN` para el POST. El GET devuelve HTTP `200` con el débito. En el mock, la última línea de `WS_Transferencia` debe tener `contador=1`. Conserva el `X-Correlation-Id` del POST y del GET para contrastar cada recorrido en los tres procesos.

Para repetir el recorrido con éxito, reinicia el mock en `SUCCESS` y vuelve a usar los mismos comandos REST. El POST devuelve `200 EXECUTION_CONFIRMED` y el GET recupera la misma referencia. Para C03, inicia el mock con `--query-error=true` y ejecuta el GET. El conector reenvía el Fault HTTP `500` del core y el adaptador devuelve `502 CORE_SOAP_FAULT`.

La ventana nocturna y la cuota B2B se configuran en el conector. Un rechazo anterior al despacho deja el contador monetario del mock en cero cuando la instancia empieza vacía. [Configuración y recorridos del conector](../core-connector/README.md)
