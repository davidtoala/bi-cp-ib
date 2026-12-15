# Aclaraciones de ejemplos

Cada subcarpeta usa el nombre de la operación del WSDL. Los archivos `<escenario>_req.xml` contienen sobres SOAP de solicitud y los `<escenario>_res.xml` contienen sobres de respuesta.

- [`WS_Transferencia`](WS_Transferencia/) incluye las respuestas con código `00` y `99`. En `AMBIGUOUS_TIMEOUT`, el simulador demora la misma respuesta `00`.
- [`WS_ConsultaTransferencia`](WS_ConsultaTransferencia/) incluye la consulta con coincidencias, la lista vacía y el Fault de consulta.

El README del módulo contiene las rutas, las cabeceras y los comandos de [peticiones directas al simulador](../README.md#peticiones-directas-al-simulador).
