# Aclaraciones de ejemplos

Cada subcarpeta usa el `operationId` del contrato. Los archivos `<escenario>_req.json` contienen cuerpos de solicitud y los `<escenario>_res.json` contienen cuerpos de respuesta. [OpenAPI de payment-store](../contracts/payment-store.openapi.yaml)

| Operación | Solicitud |
|---|---|
| [`registerPayment`](registerPayment/) | `PUT /internal/v1/payments/{paymentId}` con los datos de la orden. |
| [`getPayment`](getPayment/) | `GET /internal/v1/payments/{paymentId}` sin cuerpo. |
| [`reservePayment`](reservePayment/) | `POST /internal/v1/payments/{paymentId}/attempts` sin cuerpo. |
| [`markPossibleDispatch`](markPossibleDispatch/) | `PUT /internal/v1/payments/{paymentId}/attempts/{attemptId}/dispatch-marker` sin cuerpo. |
| [`recordAttemptResult`](recordAttemptResult/) | `PUT /internal/v1/payments/{paymentId}/attempts/{attemptId}/result` con el resultado del intento. |

Los comandos de las operaciones sin cuerpo usan los identificadores creados durante el recorrido manual. [Consulta](../README.md#cu02-consultar-la-orden-y-su-último-intento) · [Reserva](../README.md#cu03-reservar-la-orden-y-crear-el-intento) · [Marca](../README.md#cu04-registrar-la-marca-de-posible-envío)

El alta y el cierre comparten el ejemplo de respuesta `400 INVALID_REQUEST`. [Solicitud inválida](registerPayment/solicitud_invalida_res.json)
