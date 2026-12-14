# Reglas de transfer-executor

- Usa el OpenAPI en `contracts/` como fuente del límite REST del ejecutor. Revisa conjuntamente los OpenAPI de `payment-store` y `core-adapter` al cambiar un mapeo entre módulos.
- La elegibilidad de las órdenes, las transiciones persistidas y el Outbox pertenecen a `payment-store`. La admisión y la evidencia del tramo SOAP pertenecen a la cadena del core.
