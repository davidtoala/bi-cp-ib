# Aclaraciones de ejemplos

Cada subcarpeta usa el nombre de la operación del WSDL. Los archivos `<escenario>_req.xml` contienen sobres SOAP de solicitud y los `<escenario>_res.xml` contienen sobres de respuesta.

- [`WS_Transferencia`](WS_Transferencia/) agrupa la solicitud, las respuestas de negocio, el timeout y el error de transporte. El [XML truncado](WS_Transferencia/xml_truncado_req.xml) ejercita el rechazo `400` con cuerpo vacío.
- [`WS_ConsultaTransferencia`](WS_ConsultaTransferencia/) agrupa la solicitud, los resultados de consulta y los Faults observados en esa ruta. El [Fault de selector incompatible](WS_ConsultaTransferencia/selector_incompatible_res.xml) corresponde al caso que envía el cuerpo de transferencia a la ruta de consulta.

Los Faults propios de ventana y cupo están definidos en [`contracts/connector/`](../contracts/connector/). Los comandos y las cabeceras de cada escenario están en los [recorridos manuales](../README.md#recorridos-manuales-con-core-mock).
