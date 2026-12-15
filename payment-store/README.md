# payment-store

API System que conserva las órdenes aprobadas del arquetipo de pagos a proveedores. `transfer-executor` reserva la orden, registra la marca de posible envío y proyecta el resultado de `core-adapter`. Ante un resultado `UNKNOWN`, el almacén conserva la evidencia en `PENDING_RECONCILIATION` y rechaza una nueva reserva para impedir un segundo débito. El Outbox termina en la persistencia local de `PAYMENT_STATUS_CHANGED`.

## Arquitectura

| Capa | Responsabilidad |
|---|---|
| `domain` | Orden, intento, datos de transferencia, elegibilidad temporal y clasificación de resultados en Java. |
| `application` | Casos de uso de alta, consulta, reserva, marca y cierre. El puerto `PaymentStore` delimita las escrituras transaccionales. |
| `adapters/in/web` | Spring MVC, validación del JSON y UUID, DTO, Problem Details y trazabilidad de cada petición. |
| `adapters/out/persistence` | Spring JDBC, H2 en archivo, consulta de orden y último intento, bloqueo por orden y persistencia del Outbox. |
| `configuration` | Composición de dependencias y reloj UTC inyectable. |

La reserva actualiza la orden e inserta el intento en una transacción. La marca y el cierre bloquean la misma fila de la orden. El cierre confirma el intento, la nueva versión de la orden y el evento Outbox juntos. La clave de la orden protege el alta concurrente y la pareja `(payment_id, payment_version)` identifica de forma única el evento de cierre.

El caso práctico, entregable 6 y sección 7, pide una base ejecutable y reutilizable que proteja contra el doble débito y haga observable el timeout ambiguo. Para extender el arquetipo a otra API, define primero su contrato y las reglas de transición, implementa un puerto local de persistencia y conserva una prueba del resultado incierto, de su consulta y de su exclusión de la reserva. La demostración integrada usa `core-adapter → core-connector → core-mock`. El simulador puede registrar el débito y demorar la respuesta más de los ocho segundos de espera del conector. Los recorridos de este módulo usan `curl.exe` y los JSON sintéticos para reportar directamente esos resultados. La conciliación y la validación de consentimiento pertenecen a flujos posteriores.

## Configuración y compilación en Windows PowerShell

Ejecuta desde `payment-store`. Las versiones efectivas son Java `25.0.5.0.3` LTS, Maven Wrapper `3.3.4` con Apache Maven `3.10.3`, Spring Boot `4.2.0`, Spring JDBC `7.1.0` y H2 `2.5.252`.

| Configuración | Valor local | Variable de entorno |
|---|---|---|
| Dirección HTTP | `127.0.0.1` | `SERVER_ADDRESS` |
| Puerto | `8083` | `SERVER_PORT` |
| URL H2 | `jdbc:h2:file:./data/payment-store` | `SPRING_DATASOURCE_URL` |
| Usuario H2 | `sa` | `SPRING_DATASOURCE_USERNAME` |
| Contraseña H2 | Vacía | `SPRING_DATASOURCE_PASSWORD` |
| Inicialización SQL | `always`, con [schema.sql](src/main/resources/schema.sql) | `SPRING_SQL_INIT_MODE` |
| Archivo de la base | `payment-store/data/payment-store.mv.db` | Determinado por la URL y el directorio de ejecución. |

La demo usa HTTP local. El archivo de H2 se crea al arrancar y conserva las órdenes entre ejecuciones. Cada alta de un recorrido prepara sus propios datos.

Esta preparación mantiene la distribución del Wrapper, las dependencias y los temporales dentro del módulo durante la sesión de PowerShell. [Documentación de Maven Wrapper](https://maven.apache.org/tools/wrapper/)

```powershell
$cache = Join-Path (Get-Location).Path '.mvn\local'
$buildTemp = New-Item -Path (Join-Path $cache 'tmp') -ItemType Directory -Force
$env:MAVEN_USER_HOME = $cache
$env:TEMP = $buildTemp.FullName
$env:TMP = $buildTemp.FullName
$repo = "-Dmaven.repo.local=$cache/repository"

java -version
.\mvnw.cmd -version
.\mvnw.cmd dependency:tree '-Dincludes=org.springframework.boot:*,com.h2database:h2,org.springframework:spring-jdbc' $repo
.\mvnw.cmd clean compile $repo
.\mvnw.cmd test $repo
.\mvnw.cmd verify '-DskipUnitTests=true' $repo
.\mvnw.cmd clean package $repo
.\mvnw.cmd clean verify $repo
```

`clean package` y `clean verify` generan `target/payment-store.jar`. Para iniciar el servicio usa uno de estos comandos. Detén el proceso con `Ctrl+C` antes de cambiar de comando o abrir el archivo H2 desde otra JVM.

```powershell
.\mvnw.cmd spring-boot:run $repo
```

```powershell
java -jar .\target\payment-store.jar
```

## Contrato HTTP

[OpenAPI 3.1 de payment-store](contracts/payment-store.openapi.yaml) define las rutas y las variantes JSON. Los identificadores de orden e intento tienen formato UUID. Todas las respuestas incluyen `X-Correlation-Id`. Si se omite en la solicitud, se genera un UUID. Las escrituras con cuerpo reciben `Content-Type: application/json`. [Ejemplos por operación](examples/README.md)

| Método y ruta relativa a `/internal/v1/payments` | Cuerpo | Respuesta satisfactoria |
|---|---|---|
| `PUT /{paymentId}` | Datos de transferencia | `201` con `Location` o `200` con la orden vigente al repetir el alta. |
| `GET /{paymentId}` | Sin cuerpo | `200` con la orden y su último intento, si existe. |
| `POST /{paymentId}/attempts` | Sin cuerpo | `201` con `Location`, la orden `PROCESSING` y el intento en `lastAttempt`. |
| `PUT /{paymentId}/attempts/{attemptId}/dispatch-marker` | Sin cuerpo | `201` con la primera marca o `200` con la marca original. |
| `PUT /{paymentId}/attempts/{attemptId}/result` | Resultado del ejecutor | `201` con el intento cerrado o `200` con el cierre original. |

Los errores usan `application/problem+json` con `type`, `title`, `status`, `detail`, `reasonCode` y `correlationId`. Los rechazos de negocio incluyen `instance`. La reserva prematura incluye `retryAt`.

| HTTP | Motivos |
|---|---|
| `400` | `INVALID_REQUEST` |
| `404` | `PAYMENT_NOT_FOUND`, `PAYMENT_ATTEMPT_NOT_FOUND` |
| `409` | `PAYMENT_DATA_CONFLICT`, `PAYMENT_NOT_RESERVABLE`, `PAYMENT_RETRY_NOT_DUE`, `PAYMENT_ATTEMPT_NOT_ACTIVE`, `PAYMENT_DISPATCH_MARK_REQUIRED`, `PAYMENT_ATTEMPT_RESULT_CONFLICT` |
| `500` | `PAYMENT_STORE_ERROR` |

## Preparación de los recorridos

Ejecuta este bloque en otra sesión de PowerShell con el servicio levantado. Cada llamada a `New-DemoOrder` usa un UUID nuevo por defecto. Los ejemplos JSON usan el UUID `9a682c35-52df-4ad5-93c8-54ce39230ec4` y la correlación `demo-e03-001`. Puedes pasar ese UUID a `New-DemoOrder` al iniciar con una base nueva.

```powershell
$api = 'http://127.0.0.1:8083/internal/v1/payments'
$cid = 'demo-e03-001'

function New-DemoOrder([string]$id = [guid]::NewGuid().ToString()) {
    $url = "$api/$id"
    curl.exe --silent --show-error --include --request PUT "$url" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\alta_orden_req.json' | Out-Host
    return $url
}

function New-DemoAttempt([switch]$Mark) {
    $payment = New-DemoOrder
    $reply = curl.exe --silent --show-error --include --request POST "$payment/attempts" --header "X-Correlation-Id: $cid"
    $reply | Out-Host
    $attemptId = ($reply[-1] | ConvertFrom-Json).lastAttempt.attemptId
    if (-not $attemptId) { throw 'La reserva debe devolver lastAttempt.attemptId' }
    $attempt = "$payment/attempts/$attemptId"
    if ($Mark) {
        curl.exe --silent --show-error --include --request PUT "$attempt/dispatch-marker" --header "X-Correlation-Id: $cid" | Out-Host
    }
    [pscustomobject]@{ Payment = $payment; Attempt = $attempt; AttemptId = $attemptId }
}
```

`$reply[-1]` toma la línea del cuerpo JSON de la respuesta de reserva. Si ejecutas la reserva directamente en consola, copia el `attemptId` que aparece en `lastAttempt` y úsalo en las dos rutas del intento.

### CU01. Registrar una orden aprobada

El importe admite hasta 17 dígitos enteros significativos y dos decimales. La equivalencia de la orden usa el valor decimal, las cuentas y el código de banco como texto, y la moneda `USD`.

| Escenario | Estado inicial y entrada | Respuesta y evidencia |
|---|---|---|
| Registrar una orden nueva · Positivo | UUID nuevo con [alta_orden_req.json](examples/registerPayment/alta_orden_req.json). | `201` con `Location` y [orden aprobada](examples/registerPayment/alta_orden_res.json). Inserta una orden `APPROVED` v1, con cuentas textuales y cero intentos. |
| Repetir el alta · Positivo | Orden existente con la misma transferencia. [Alta equivalente](examples/registerPayment/alta_orden_equivalente_req.json) expresa `125.5`. | `200` con la [orden vigente](examples/registerPayment/alta_orden_res.json). Conserva versión e historial. |
| Reutilizar el ID con otro importe · Negativo | Orden existente con `125.50`. [Alta en conflicto](examples/registerPayment/alta_orden_conflicto_req.json) envía `126.50`. | [`409 PAYMENT_DATA_CONFLICT`](examples/registerPayment/alta_orden_conflicto_res.json). Persiste el importe y la versión originales. |
| Registrar datos inválidos · Negativo | UUID nuevo con importe `0.00`, o UUID mal formado con datos válidos. | [`400 INVALID_REQUEST`](examples/registerPayment/solicitud_invalida_res.json). Cero filas creadas. |

```powershell
# Alta nueva
$payment = "$api/$([guid]::NewGuid())"
curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\alta_orden_req.json'

# Repetición equivalente y conflicto sobre órdenes preparadas por separado
$payment = New-DemoOrder
curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\alta_orden_equivalente_req.json'
$payment = New-DemoOrder
curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\alta_orden_conflicto_req.json'

# Importe y UUID inválidos
$payment = "$api/$([guid]::NewGuid())"
curl.exe --include --request PUT "$payment" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\solicitud_invalida_req.json'
curl.exe --include --request PUT "$api/1-1-1-1-1" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\registerPayment\alta_orden_req.json'
```

### CU02. Consultar la orden y su último intento

| Escenario | Estado inicial y entrada | Respuesta y evidencia |
|---|---|---|
| Consultar una orden incierta · Positivo | Orden cuya última ejecución cerró con `UNKNOWN`. Ejecuta el recorrido de incertidumbre de CU05 para preparar `$timeoutPayment`. | `200` con [orden pendiente](examples/getPayment/orden_pendiente_res.json) y el intento de mayor número, incluidos marca y resultado. Lectura de la orden y del intento persistidos. |
| Consultar una orden inexistente · Negativo | UUID válido sin alta previa. | [`404 PAYMENT_NOT_FOUND`](examples/getPayment/orden_inexistente_res.json). Sin escrituras. |

```powershell
curl.exe --include --request GET "$timeoutPayment" --header "X-Correlation-Id: $cid"
curl.exe --include --request GET "$api/$([guid]::NewGuid())" --header "X-Correlation-Id: $cid"
```

### CU03. Reservar la orden y crear el intento

| Escenario | Estado inicial y entrada | Respuesta y evidencia |
|---|---|---|
| Reservar aprobada o diferida habilitada · Positivo | `APPROVED`, o `DEFERRED` con `retryAt <= now`. | `201` con `Location` y [orden reservada](examples/reservePayment/orden_reservada_res.json). Ajusta la versión, limpia `retryAt` y crea el siguiente intento. |
| Dos reservas simultáneas · Negativo para la perdedora | Dos `POST` contra la misma orden `APPROVED`. | Un `201` y un [`409 PAYMENT_NOT_RESERVABLE`](examples/reservePayment/orden_no_reservable_res.json). La orden queda en v2 con un intento. |
| Reservar antes de `retryAt` · Negativo | Orden `DEFERRED` con fecha futura. | [`409 PAYMENT_RETRY_NOT_DUE`](examples/reservePayment/reserva_prematura_res.json). Conserva versión e intentos. |
| Reservar una orden con posible débito · Negativo | Orden `PENDING_RECONCILIATION` tras el recorrido de incertidumbre de CU05. | [`409 PAYMENT_NOT_RESERVABLE`](examples/reservePayment/orden_no_reservable_res.json). El intento cerrado sigue siendo el último. |

```powershell
$payment = New-DemoOrder
curl.exe --include --request POST "$payment/attempts" --header "X-Correlation-Id: $cid"
curl.exe --include --request POST "$timeoutPayment/attempts" --header "X-Correlation-Id: $cid"
```

#### Dos reservas en paralelo

Cada trabajo prepara su llamada y espera la misma señal. Conserva `$raceId` para la consulta SQL posterior.

```powershell
$racePayment = New-DemoOrder
$raceId = ($racePayment -split '/')[-1]
$gate = Join-Path (Resolve-Path '.\target').Path "reserva-$raceId"

$jobs = @(foreach ($n in 1..2) {
    Start-Job -ArgumentList $racePayment, "$cid-race-$n", $gate, $n -ScriptBlock {
        param($payment, $correlation, $gate, $n)
        New-Item -Path "$gate.$n" -ItemType File | Out-Null
        $limit = [DateTimeOffset]::UtcNow.AddSeconds(20)
        while (-not (Test-Path -LiteralPath "$gate.go")) {
            if ([DateTimeOffset]::UtcNow -gt $limit) { throw 'Tiempo agotado antes de la salida' }
            Start-Sleep -Milliseconds 10
        }
        curl.exe --silent --show-error --max-time 10 --include --request POST "$payment/attempts" --header "X-Correlation-Id: $correlation"
        if ($LASTEXITCODE -ne 0) { throw 'Falló la llamada de reserva' }
    }
})
try {
    $limit = [DateTimeOffset]::UtcNow.AddSeconds(20)
    while (-not (Test-Path -LiteralPath "$gate.1") -or -not (Test-Path -LiteralPath "$gate.2")) {
        if ([DateTimeOffset]::UtcNow -gt $limit) { throw 'Los trabajos no llegaron a la señal de salida' }
        Start-Sleep -Milliseconds 10
    }
    New-Item -Path "$gate.go" -ItemType File | Out-Null
    $jobs | Wait-Job -Timeout 20 | Out-Null
    $replies = @(foreach ($job in $jobs) {
        $lines = @(Receive-Job -Job $job -ErrorAction Stop)
        [pscustomobject]@{
            Status = [int](($lines[0] -split ' ')[1])
            Correlation = ($lines | Where-Object { $_ -match '^X-Correlation-Id:' }) -replace '^X-Correlation-Id:\s*', ''
            Body = $lines[-1] | ConvertFrom-Json
        }
    })
    $replies | ConvertTo-Json -Depth 12
    if ((($replies.Status | Sort-Object) -join ',') -ne '201,409') { throw 'Se esperaba un 201 y un 409' }
} finally {
    $jobs | Remove-Job -Force
    Remove-Item -LiteralPath "$gate.1", "$gate.2", "$gate.go" -ErrorAction SilentlyContinue
}
```

#### Fecha mínima de reserva

Genera `retryAt` después de marcar el intento y consulta de inmediato. Espera `409 PAYMENT_RETRY_NOT_DUE` con la misma fecha. Al alcanzarla, espera `201` con v4, otro `attemptId` y `attemptNumber: 2`. La primera reserva dejó la orden en v2 y el cierre diferido la llevó a v3.

```powershell
$deferred = New-DemoAttempt -Mark
$deferredId = ($deferred.Payment -split '/')[-1]
$resultUrl = "$($deferred.Attempt)/result"
$retryAt = [DateTimeOffset]::UtcNow.AddSeconds(15)
$retryJson = Join-Path (Resolve-Path '.\target').Path 'resultado-fecha-minima.json'
@{ outcome = 'NOT_SENT'; reasonCode = 'CORE_NIGHT_WINDOW'; retryAt = $retryAt.ToString('o') } |
    ConvertTo-Json -Compress | Set-Content -LiteralPath $retryJson -Encoding Ascii
curl.exe --include --request PUT "$resultUrl" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "@$retryJson"
curl.exe --include --request POST "$($deferred.Payment)/attempts" --header "X-Correlation-Id: $cid"
while ([DateTimeOffset]::UtcNow -lt $retryAt) { Start-Sleep -Milliseconds 100 }
curl.exe --include --request POST "$($deferred.Payment)/attempts" --header "X-Correlation-Id: $cid"

# Mismo instante con otro desplazamiento y el intento original
@{ outcome = 'NOT_SENT'; reasonCode = 'CORE_NIGHT_WINDOW'; retryAt = $retryAt.ToOffset([TimeSpan]::FromHours(-5)).ToString('o') } |
    ConvertTo-Json -Compress | Set-Content -LiteralPath $retryJson -Encoding Ascii
curl.exe --include --request PUT "$resultUrl" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "@$retryJson"
```

La última respuesta es `200` con el cierre original y su fecha mínima. La consulta de la orden conserva el intento nuevo.

### CU04. Registrar la marca de posible envío

Para la primera marca, el intento debe ser el activo de una orden `PROCESSING` y pertenecer a esa orden. El ejecutor continúa con el envío cuando recibe `201`.

| Escenario | Estado inicial y entrada | Respuesta y evidencia |
|---|---|---|
| Marcar el intento activo · Positivo | Orden recién reservada. `PUT` sin cuerpo. | `201` con [la marca](examples/markPossibleDispatch/marca_envio_res.json). Persiste `possibleSendAt` en el intento y conserva la versión de la orden. |
| Repetir la marca · Positivo | El mismo intento ya tiene marca, incluso después del cierre. | `200` con [el mismo instante](examples/markPossibleDispatch/marca_envio_res.json). Conserva la marca original. |
| Usar un intento de otra orden · Negativo | Orden existente e identificador de un intento ajeno. | [`404 PAYMENT_ATTEMPT_NOT_FOUND`](examples/markPossibleDispatch/intento_inexistente_res.json). Sin cambios en la orden ni el intento. |

```powershell
$newAttempt = New-DemoAttempt
curl.exe --include --request PUT "$($newAttempt.Attempt)/dispatch-marker" --header "X-Correlation-Id: $cid"

$marked = New-DemoAttempt -Mark
curl.exe --include --request PUT "$($marked.Attempt)/dispatch-marker" --header "X-Correlation-Id: $cid"

$foreignAttempt = New-DemoAttempt
$otherPayment = New-DemoOrder
curl.exe --include --request PUT "$otherPayment/attempts/$($foreignAttempt.AttemptId)/dispatch-marker" --header "X-Correlation-Id: $cid"
```

### CU05. Registrar el resultado, cambiar el estado y guardar el evento

El código HTTP del adaptador informa del resultado de la llamada monetaria. El código HTTP de este módulo informa de la escritura. Un cierre nuevo exige marca de posible envío, incrementa la versión de estado y agrega un evento con la correlación de la reserva. Para los cierres diferidos, el mismo `retryAt` se persiste en la orden, el intento y el evento.

| Escenario | Estado inicial y cuerpo | Respuesta y evidencia |
|---|---|---|
| Confirmación del core · Positivo | Intento marcado. [`EXECUTION_CONFIRMED`](examples/recordAttemptResult/cierre_ejecutado_req.json) con `coreCode: "00"` y referencia opcional. | `201` con [cierre `EXECUTED`](examples/recordAttemptResult/cierre_ejecutado_res.json). Orden v3 y un evento con ese estado. |
| Rechazo previo temporal · Positivo | Intento marcado. `NOT_SENT` con [ventana](examples/recordAttemptResult/cierre_diferido_ventana_req.json) o [cupo](examples/recordAttemptResult/cierre_diferido_cupo_req.json) y fecha mínima. | `201` con cierre `DEFERRED` por [ventana](examples/recordAttemptResult/cierre_diferido_ventana_res.json) o por [cupo](examples/recordAttemptResult/cierre_diferido_cupo_res.json). Orden v3 y un evento con la misma fecha mínima. |
| Rechazo SOAP definitivo · Negativo de negocio | Intento marcado. [`INVALID_SOAP_OPERATION`](examples/recordAttemptResult/cierre_fallido_req.json). | `201` con [cierre `FAILED`](examples/recordAttemptResult/cierre_fallido_res.json). Orden v3, un evento y `retryAt` ausente. |
| Timeout ambiguo o código 99 · Negativo de negocio | Intento marcado. `UNKNOWN` con [timeout](examples/recordAttemptResult/cierre_timeout_req.json) o [código 99](examples/recordAttemptResult/cierre_codigo_99_req.json). | `201` con cierre `PENDING_RECONCILIATION` por [timeout](examples/recordAttemptResult/cierre_timeout_res.json) o [código 99](examples/recordAttemptResult/cierre_codigo_99_res.json). Conserva la evidencia y un evento en v3, con consulta posterior `200`. |
| Repetir un resultado guardado · Positivo | Intento cerrado. Cuerpo equivalente al original. | `200` con el [cierre original](examples/recordAttemptResult/cierre_timeout_res.json). Mantiene versión y evento, incluso si ya existe un intento posterior como en CU03. |
| Cambiar un resultado guardado · Negativo | Timeout persistido. Envía [código 99](examples/recordAttemptResult/cierre_codigo_99_req.json) al mismo intento. | [`409 PAYMENT_ATTEMPT_RESULT_CONFLICT`](examples/recordAttemptResult/resultado_conflicto_res.json). Conserva el cierre original. |
| Cerrar sin marca · Negativo | Intento activo con `possibleSendAt` ausente. [Resultado válido](examples/recordAttemptResult/cierre_timeout_req.json). | [`409 PAYMENT_DISPATCH_MARK_REQUIRED`](examples/recordAttemptResult/marca_requerida_res.json). Preserva orden e intento abiertos y Outbox vacío para esa orden. |
| Enviar un resultado incoherente · Negativo | Intento marcado. `UNKNOWN` [con fecha mínima](examples/recordAttemptResult/resultado_invalido_req.json) o `NOT_SENT` temporal [sin fecha mínima](examples/recordAttemptResult/resultado_sin_retry_at_req.json). | [`400 INVALID_REQUEST`](examples/registerPayment/solicitud_invalida_res.json). Mantiene la orden `PROCESSING` y el intento abierto. |

#### Confirmación, rechazo definitivo y cupo

La ventana nocturna se reproduce con un instante dinámico en el recorrido de fecha mínima de CU03. Usa también un instante dinámico para el cupo y conserva `$quotaId` para comparar los tres `retryAt` en SQL.

```powershell
$executed = New-DemoAttempt -Mark
curl.exe --include --request PUT "$($executed.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\recordAttemptResult\cierre_ejecutado_req.json'

$failed = New-DemoAttempt -Mark
curl.exe --include --request PUT "$($failed.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\recordAttemptResult\cierre_fallido_req.json'

$quota = New-DemoAttempt -Mark
$quotaId = ($quota.Payment -split '/')[-1]
$quotaJson = Join-Path (Resolve-Path '.\target').Path 'resultado-cupo-dinamico.json'
@{ outcome = 'NOT_SENT'; reasonCode = 'CORE_TPS_QUOTA_EXCEEDED'; retryAt = [DateTimeOffset]::UtcNow.AddMinutes(10).ToString('o') } |
    ConvertTo-Json -Compress | Set-Content -LiteralPath $quotaJson -Encoding Ascii
curl.exe --include --request PUT "$($quota.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "@$quotaJson"
curl.exe --include --request GET "$($quota.Payment)" --header "X-Correlation-Id: $cid"
```

#### Timeout, código 99 y bloqueo de otra reserva

Ejecuta cada resultado sobre una orden nueva. `New-DemoAttempt -Mark` hace el alta, reserva la orden, toma el UUID de `lastAttempt.attemptId` y confirma la marca. El cierre devuelve `201`, la consulta devuelve `200` con v3 y el nuevo `POST` devuelve `409 PAYMENT_NOT_RESERVABLE`. Repetir el cierre devuelve `200` con el mismo UUID, `completedAt` y resultado. Repetir la marca devuelve `200` con el `possibleSendAt` original. Conserva ambos ID para verificar el Outbox y el reinicio.

```powershell
foreach ($file in 'cierre_timeout_req.json', 'cierre_codigo_99_req.json') {
    $scenario = New-DemoAttempt -Mark
    $payment = $scenario.Payment
    $attempt = $scenario.Attempt
    $body = "@.\examples\recordAttemptResult\$file"
    curl.exe --include --request PUT "$attempt/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "$body"
    curl.exe --include --request GET "$payment" --header "X-Correlation-Id: $cid"
    curl.exe --include --request POST "$payment/attempts" --header "X-Correlation-Id: $cid"
    curl.exe --include --request PUT "$attempt/result" --header "X-Correlation-Id: $cid-replay" --header 'Content-Type: application/json' --data-binary "$body"
    curl.exe --include --request PUT "$attempt/dispatch-marker" --header "X-Correlation-Id: $cid-replay"
    curl.exe --include --request GET "$payment" --header "X-Correlation-Id: $cid"

    if ($file -eq 'cierre_timeout_req.json') {
        $timeoutPayment = $payment
        $timeoutId = ($payment -split '/')[-1]
    } else {
        $code99Id = ($payment -split '/')[-1]
    }
}
```

#### Conflicto de cierre y validación

```powershell
$closed = New-DemoAttempt -Mark
curl.exe --include --request PUT "$($closed.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\recordAttemptResult\cierre_timeout_req.json'
curl.exe --include --request PUT "$($closed.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\recordAttemptResult\cierre_codigo_99_req.json'

$unmarked = New-DemoAttempt
curl.exe --include --request PUT "$($unmarked.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary '@.\examples\recordAttemptResult\cierre_timeout_req.json'

foreach ($file in 'resultado_invalido_req.json', 'resultado_sin_retry_at_req.json') {
    $invalid = New-DemoAttempt -Mark
    curl.exe --include --request PUT "$($invalid.Attempt)/result" --header "X-Correlation-Id: $cid" --header 'Content-Type: application/json' --data-binary "@.\examples\recordAttemptResult\$file"
}
```

## Inspección de H2

### DDL original

Desde el módulo, copia el driver resuelto por Maven y ejecuta tal cual el DDL en una base de verificación bajo `target`. `IFEXISTS=TRUE` en la inspección obliga a abrir la base previamente creada.

```powershell
.\mvnw.cmd dependency:copy-dependencies '-DincludeArtifactIds=h2' $repo
$driver = (Resolve-Path '.\target\dependency\h2-2.5.252.jar').Path
$ddlUrl = 'jdbc:h2:file:./target/ddl-verification'

java -cp "$driver" org.h2.tools.RunScript -url "$ddlUrl" -user sa -script '.\src\main\resources\schema.sql'
java -cp "$driver" org.h2.tools.Shell -url "$ddlUrl;IFEXISTS=TRUE" -user sa -sql "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' ORDER BY TABLE_NAME;"
```

Se observaron tres filas en el catálogo, `OUTBOX_EVENT`, `PAYMENT_ATTEMPT` y `PAYMENT_ORDER`. El catálogo también confirmó nueve columnas `TIMESTAMP WITH TIME ZONE` con precisión 9. El JAR inició su propia base `data/payment-store.mv.db` con el mismo inicializador y respondió al alta y a la consulta.

### Reserva, Outbox y reinicio

Después de ejecutar la carrera, los cierres inciertos, CU03 con fecha mínima y el cierre por cupo, detén el servicio con `Ctrl+C`. En la sesión que conserva los identificadores de los recorridos, abre el mismo archivo con H2 Shell. Si cambiaste la URL, usa ese valor con el parámetro `IFEXISTS=TRUE`.

```powershell
$driver = (Resolve-Path '.\target\dependency\h2-2.5.252.jar').Path
$dbUrl = 'jdbc:h2:file:./data/payment-store;IFEXISTS=TRUE'
$selection = "'$raceId', '$timeoutId', '$code99Id', '$deferredId', '$quotaId'"
$sql = @"
SELECT payment_id, payment_status, state_version, retry_at, created_at, updated_at
FROM payment_order WHERE payment_id IN ($selection) ORDER BY payment_id;
SELECT payment_id, attempt_id, attempt_number, correlation_id, reserved_at, possible_send_at,
       completed_at, outcome, resulting_status, reason_code, core_code, retry_at
FROM payment_attempt WHERE payment_id IN ($selection) ORDER BY payment_id, attempt_number;
SELECT payment_id, payment_version, event_id, event_type, payment_status, reason_code, retry_at, correlation_id, occurred_at
FROM outbox_event WHERE payment_id IN ($selection) ORDER BY payment_id, payment_version;
SELECT payment_id, COUNT(*) AS attempts
FROM payment_attempt WHERE payment_id IN ($selection) GROUP BY payment_id;
SELECT payment_id, payment_version, COUNT(*) AS events
FROM outbox_event WHERE payment_id IN ($selection) GROUP BY payment_id, payment_version;
"@
java -cp "$driver" org.h2.tools.Shell -url "$dbUrl" -user sa -sql $sql
```

| Orden | Evidencia que se debe observar |
|---|---|
| Carrera de reserva | `PROCESSING` v2, un intento número 1 con la correlación ganadora y cero eventos. |
| Timeout y código 99 | Cada orden queda `PENDING_RECONCILIATION` v3 con un intento cerrado. Cada fila Outbox tiene versión 3, la correlación original y el mismo estado, motivo e instante de cierre del intento. Cada conteo de eventos es 1 tras repetir el cierre. |
| Ventana con segunda reserva | `PROCESSING` v4, intentos 1 y 2, primer intento `DEFERRED`, un evento v3 y `retry_at` de la orden vacío. |
| Cupo | `DEFERRED` v3, un intento cerrado y un evento v3. Los tres valores `retry_at` representan el mismo instante. |

Una vez que termine el Shell, vuelve a ejecutar `java -jar .\target\payment-store.jar` con la misma ruta de base. Consulta la orden del timeout y repite la reserva para confirmar `200 PENDING_RECONCILIATION` v3 y `409 PAYMENT_NOT_RESERVABLE`.

```powershell
curl.exe --include --request GET "$api/$timeoutId" --header "X-Correlation-Id: $cid-reinicio"
curl.exe --include --request POST "$api/$timeoutId/attempts" --header "X-Correlation-Id: $cid-reinicio"
```

## Requerimientos no funcionales

| Requerimiento | Comportamiento comprobable |
|---|---|
| Reserva concurrente | Actualización condicional por clave primaria e inserción atómica del intento. H2 decide cuál reserva gana. |
| Atomicidad del cierre | Una transacción bloquea la orden y confirma intento, estado y evento para la nueva versión. |
| Idempotencia | Alta por ID y datos equivalentes, marca con el primer instante y cierre por contenido. La fecha mínima se compara por instante. |
| Incertidumbre | `PENDING_RECONCILIATION` permanece consultable y excluida de nuevas reservas. |
| Trazabilidad | Las respuestas llevan la correlación de la petición. Intento y Outbox conservan la de la reserva. El log usa la ruta como plantilla, duración, HTTP y motivo técnico. Excluye cuentas, credenciales y cuerpos. El contexto de logging se limpia al concluir. |
| Precisión | Texto para cuentas y códigos, `BigDecimal` con `DECIMAL(19,2)` para importes y marcas temporales con desplazamiento y precisión de nanosegundos. |
| Operación local | H2 en archivo inicializado por el DDL canónico. Los pasos de arranque, parada e inspección permiten repetir la demostración y comprobar persistencia. |

## Pruebas automáticas

### Surefire · 10 unitarias

| Caso | Preparación y acción | Aserción |
|---|---|---|
| `comparaDatosDeAltaPorValorDecimal` | Comparar `125.5` con `125.50` en transferencias equivalentes. | Los importes coinciden por valor y se conservan los ceros iniciales. |
| `admiteDiferidaEnRetryAt` | Evaluar una orden diferida con el reloj en el instante mínimo. | Reserva elegible. |
| `rechazaDiferidaAntesDeRetryAt` | Evaluar un nanosegundo antes. | Reserva inelegible y motivo temporal vigente. |
| `confirmaEjecucion` | Clasificar una confirmación `00` con referencia. | `EXECUTED` y referencia preservada. |
| `difiereRechazoTemporal` · 2 casos | Clasificar cada motivo temporal con fecha mínima. | `DEFERRED` y fecha preservada en ambas variantes. |
| `registraFalloPorOperacionInvalida` | Clasificar la operación SOAP incompatible. | `FAILED` y fecha mínima ausente. |
| `clasificaResultadoIncierto` · 2 casos | Clasificar timeout y error `99`. | `PENDING_RECONCILIATION` y evidencia de la variante. |
| `comparaRetryAtPorInstante` | Comparar `Z` y `-05:00` para el mismo instante. | Resultados equivalentes. |

### Failsafe · 5 integraciones con dobles

MockMvc ejecuta el filtro, controlador, validación, mapeo, Problem Details y caso de uso en el mismo proceso. Un doble en memoria implementa el puerto de salida. La suite funciona sin inicialización JDBC, servidor HTTP/SOAP ni MockServer.

| Caso | Preparación y acción | Aserción |
|---|---|---|
| `registraOrdenConLocationYCorrelacionIT` | Puerto vacío y `PUT` del ejemplo de alta. | `201`, `Location`, correlación y datos íntegros en la orden simulada. |
| `rechazaReservaDePagoInciertoIT` | Orden incierta con un intento cerrado y `POST` de reserva. | `409` Problem Details y un solo intento en el doble. |
| `recuperaMarcaExistenteIT` | Intento cerrado que ya tiene marca y `PUT` de la marca. | `200` y el instante original. |
| `registraTimeoutYExponeEstadoEnConsultaIT` | Orden activa marcada, `PUT` de timeout y `GET` posterior. | `201` para el cierre, versión y correlación del evento simulado y `200 PENDING_RECONCILIATION` en consulta. |
| `devuelveCierreRepetidoSinOtroEventoIT` | Cierre diferido original y un intento posterior. Repetición con otro desplazamiento. | `200` con el primer intento y un solo evento en el doble. |

## Resultados observados

`java -version` y `.\mvnw.cmd -version` confirmaron el JDK y la distribución Maven. `dependency:tree` resolvió Spring Boot 4.2.0, Spring JDBC 7.1.0 y H2 2.5.252. `spring-boot:run` y `java -jar .\target\payment-store.jar` iniciaron el servicio contra la base de la demo.

| Comando Maven Wrapper | Resultado |
|---|---|
| `clean compile` | Compiló el módulo con `release 25`. |
| `test` | 10 unitarias, 0 fallos, 0 errores, 0 omitidas. |
| `verify -DskipUnitTests=true` | Surefire omitido por configuración. Failsafe ejecutó 5 integraciones, 0 fallos, 0 errores, 0 omitidas. |
| `clean package` | JAR ejecutable y 10 unitarias aprobadas. |
| `clean verify` | 10 unitarias y 5 integraciones, 0 fallos, 0 errores, 0 omitidas. JAR en `target/payment-store.jar`. |

El 13 de diciembre de 2026 se ejecutaron los recorridos con `curl.exe` contra el JAR y H2 en archivo. La reserva ganadora respondió `201` con correlación `demo-race-2` y la perdedora `409` con `demo-race-1`. H2 confirmó un intento en la orden `60c82cdd-e313-4053-af14-a555764207e7`, v2. En ventana nocturna se observó `409` antes de `retryAt` y `201` con intento 2 al alcanzarlo. Se confirmaron los cuatro estados de cierre.

| Orden incierta | Resultado persistido | Evidencia de Outbox |
|---|---|---|
| `9a682c35-52df-4ad5-93c8-54ce39230ec4` | `CORE_RESPONSE_TIMEOUT`, v3. | Un evento `PAYMENT_STATUS_CHANGED` v3, `48bc5626-12ee-4f8d-b00f-fefdcfeebeb6`. |
| `0e5aa7c7-6474-4bd1-942e-504219293e8e` | `CORE_GENERAL_ERROR` con `99`, v3. | Un evento `PAYMENT_STATUS_CHANGED` v3, `fd6bf3ac-48a2-4b6e-9274-aa97b30f7d98`. |

Para ambas órdenes, repetir el cierre devolvió `200` y dejó un intento y un evento por orden. Después de reiniciar, las consultas volvieron a devolver `200 PENDING_RECONCILIATION` v3 y las nuevas reservas `409 PAYMENT_NOT_RESERVABLE`. En una base H2 de verificación bajo `target`, se forzaron fallos en la inserción del intento y del evento. El primer fallo dejó la orden `APPROVED` v1 sin intento. El segundo dejó la orden `PROCESSING` v2 con su marca original y el cierre sin confirmar.

Los reportes de prueba quedaron en `target/surefire-reports` y `target/failsafe-reports`. El recorrido local dejó las consultas HTTP y SQL en `target/manual` y la base de la demo en `data/payment-store.mv.db`.
