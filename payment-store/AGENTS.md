# Payment Store

- Mantén `contracts/payment-store.openapi.yaml` y `src/main/resources/schema.sql` como fuentes canónicas. Evalúa cambios de contrato con `transfer-executor` y con la proyección de resultados de `core-adapter`.
- Mantén las transacciones de registro, reserva y cierre dentro del almacén de pagos. El ejecutor posee las llamadas monetarias. La publicación del Outbox y la conciliación tienen sus propios límites de responsabilidad.
