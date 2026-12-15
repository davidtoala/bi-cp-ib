# Aclaraciones de ejemplos

Cada subcarpeta usa el `operationId` del contrato. Los archivos `<escenario>_req.json` contienen cuerpos de solicitud y los `<escenario>_res.json` contienen cuerpos de respuesta. [OpenAPI de core-adapter](../contracts/core-adapter.openapi.yaml)

## `executeTransfer`

El `POST /internal/v1/transfers` recibe un cuerpo JSON. Las solicitudes interbancaria e interna comparten el ejemplo de confirmación. [Interbancaria](executeTransfer/transferencia_interbancaria_req.json) · [Interna](executeTransfer/transferencia_interna_req.json) · [Inválida](executeTransfer/transferencia_invalida_req.json)

| HTTP | Cuerpos de respuesta |
|---|---|
| `200` | [Transferencia confirmada](executeTransfer/transferencia_interbancaria_res.json) |
| `400` | [Solicitud inválida](executeTransfer/transferencia_invalida_res.json) |
| `429` | [Cupo agotado](executeTransfer/cupo_agotado_res.json) |
| `500` | [Operación SOAP incompatible](executeTransfer/operacion_soap_incompatible_res.json) · [Código 99](executeTransfer/codigo_99_res.json) · [Fault del core](executeTransfer/fault_del_core_res.json) |
| `502` | [Fallo de transporte](executeTransfer/fallo_transporte_res.json) · [Respuesta SOAP inválida](executeTransfer/respuesta_soap_invalida_res.json) |
| `503` | [Ventana nocturna](executeTransfer/ventana_nocturna_res.json) |
| `504` | [Timeout del core](executeTransfer/timeout_del_core_res.json) · [Timeout del conector](executeTransfer/timeout_del_conector_res.json) |

## `queryTransfers`

El `GET /internal/v1/transfers` recibe `sourceAccount` y `date` en la URL y se envía sin cuerpo. Ejecuta la consulta después de levantar la demo local. [Arranque base](../README.md#arranque-base)

```powershell
curl.exe --include --get 'http://127.0.0.1:8082/internal/v1/transfers' `
    --data-urlencode 'sourceAccount=00001234' `
    --data-urlencode 'date=2026-12-13'
```

| HTTP | Cuerpos de respuesta |
|---|---|
| `200` | [Con coincidencias](queryTransfers/consulta_con_coincidencias_res.json) · [Sin coincidencias](queryTransfers/consulta_sin_coincidencias_res.json) |
| `400` | [Consulta inválida](queryTransfers/consulta_invalida_res.json) |
| `429` | [Cupo agotado](queryTransfers/cupo_agotado_res.json) |
| `500` | [Operación SOAP incompatible](queryTransfers/operacion_soap_incompatible_res.json) |
| `502` | [Fault del core](queryTransfers/fault_del_core_res.json) · [Fallo de transporte](queryTransfers/fallo_transporte_res.json) · [Respuesta SOAP inválida](queryTransfers/respuesta_soap_invalida_res.json) |
| `504` | [Timeout del core](queryTransfers/timeout_del_core_res.json) · [Timeout del conector](queryTransfers/timeout_del_conector_res.json) |
