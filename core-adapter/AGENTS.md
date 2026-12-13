# Reglas de core-adapter

- Usa `contracts/core-adapter.openapi.yaml` como fuente del límite REST y `../core-connector/contracts/` como fuente del límite SOAP. Verifica la compatibilidad de ambos contratos al cambiar un mapeo.
- Conserva en el adaptador la traducción de evidencia y la certeza del despacho. La admisión pertenece al conector. El estado de la orden, la idempotencia y la conciliación pertenecen al flujo de pagos.
