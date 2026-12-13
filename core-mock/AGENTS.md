# Reglas de core-mock

- Usa `../core-connector/contracts/core/` como fuente del límite SOAP. Al cambiar sus WSDL, revisa la compatibilidad de las peticiones y respuestas de ejemplo.
- Mantén en el conector las políticas de admisión. El estado de la orden, la idempotencia y la conciliación pertenecen al flujo de pagos.
