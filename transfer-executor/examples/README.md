# Aclaraciones de ejemplos

La convención usa una subcarpeta por `operationId` y un nombre por escenario. Los cuerpos JSON de solicitud usan `<escenario>_req.json` y los de respuesta `<escenario>_res.json`. [Contrato del ejecutor](../contracts/transfer-executor.openapi.yaml)

## `executePayment`

El `POST /internal/v1/payments/{paymentId}/executions` recibe el UUID de la orden en la ruta y se envía sin cuerpo. `X-Correlation-Id` es opcional. Cualquier cuerpo, incluido `{}`, devuelve `400 INVALID_REQUEST`.

Para reproducir la llamada, usa el UUID de una orden aprobada en el puerto `18084` de la demo. [Preparación de la demo](../README.md#preparación-común)

```powershell
$paymentId = Read-Host 'UUID de la orden aprobada'
curl.exe --include --retry 0 --max-time 45 --request POST `
    --header "X-Correlation-Id: demo-ejecucion-$paymentId" `
    "http://127.0.0.1:18084/internal/v1/payments/$paymentId/executions"
```

Cada archivo de [executePayment/](executePayment/) contiene el cuerpo de respuesta de un escenario del POST. Los errores asociados a un pago incluyen `instance` con la ruta de ejecución.
