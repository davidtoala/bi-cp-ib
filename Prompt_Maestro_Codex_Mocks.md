# Prompt maestro para generar prompts Codex de mocks

Genera un único **prompt de implementación para Codex** en español técnico, con nombre `Prompt_Codex_<MOCK>.md`. El prompt debe servir para implementar un mock local con **MockServer 9.4.1**. Usa los contratos y escenarios de esta solicitud para definir el comportamiento del mock.

## Datos de entrada

```text
MOCK = {{nombre del mock}}
DIRECTORIO = {{ruta del módulo desde la raíz del repositorio}}
CONSUMIDOR = {{componente que invocará al mock}}
PROTOCOLO = {{protocolo y formato de los mensajes}}
CONTRATOS = {{rutas, archivos adjuntos o definiciones vigentes}}
OPERACIONES = {{operaciones que se deben simular}}
ESCENARIOS = {{casos requeridos, descritos con la ficha de la sección 3}}
CONFIGURACIÓN LOCAL = {{puerto y otros valores ya decididos, si aplican}}
```

Extrae métodos, rutas, campos, cabeceras y respuestas de los contratos aportados. Para REST/JSON usa el OpenAPI acordado cuando esté disponible. Para SOAP usa los WSDL, XSD y ejemplos de Fault aportados. Si falta un dato que cambie el comportamiento, identifica el punto pendiente y usa el contrato disponible para definir el resto.

## Contenido del prompt de implementación

### 1. Alcance y contrato

Identifica qué dependencia se simula, quién la consume y qué necesita comprobar con ella. Enumera las operaciones solicitadas con su método, ruta o acción SOAP. Usa datos sintéticos y conserva las rutas de los contratos canónicos del repositorio.

### 2. Proyecto ejecutable

- Cada mock es un proyecto Java independiente con su `pom.xml`, clase `main`, `README.md` y JAR ejecutable en `target/`. Usa **Java 25 LTS**, Maven Wrapper para Windows y **MockServer 9.4.1 embebido**. Verifica la resolución de la dependencia y registra el error concreto si falla.
- Arranca MockServer sobre HTTP en `127.0.0.1` con puerto configurable. Informa cuándo el proceso está listo y libera el puerto al detenerlo. Conserva los parámetros de arranque vigentes si el módulo ya existe.
- Usa expectativas de MockServer para respuestas fijas. Si un escenario requiere estado, conserva en memoria únicamente los datos necesarios y define cómo se reinician. Si requiere demoras o conteos, especifica sus valores y el efecto observable a partir de la solicitud.
- Cuando aplique, propaga el identificador de correlación y registra la operación, el conteo de solicitudes y el resultado. Usa logs sin datos sensibles ni cuerpos completos.

### 3. Escenarios soportados

Documenta cada escenario solicitado con esta ficha.

```text
Escenario
    Nombre
    Descripción
    Tipo: positivo o negativo
    Datos de entrada: estado inicial, ruta u operación, cabeceras, parámetros y cuerpo con ejemplo JSON o XML cuando aplique
    Comportamiento y validaciones: pasos, reglas, ejemplos de valores y efecto en llamadas o persistencia cuando aplique
    Datos de salida: estado HTTP, cabeceras, ejemplo JSON o XML cuando aplique, estado y efectos esperados
```

Indica cómo seleccionar el escenario cuando una misma solicitud admita distintas respuestas. Si el caso modifica el estado en memoria o un contador, indica cómo comprobarlo.

Guarda los cuerpos de ejemplo como archivos independientes, en JSON o XML según el contrato.

- Usa una subcarpeta de `examples/` por operación. Nombra los cuerpos de solicitud `<escenario>_req.json` o `<escenario>_req.xml` y reutiliza el archivo cuando varios escenarios compartan la entrada.
- Guarda los cuerpos de respuesta en la carpeta de la misma operación con `<escenario>_res.json` o `<escenario>_res.xml`.

Referencia los archivos en la ficha de cada escenario. Documenta el método, la ruta, los parámetros, las cabeceras y el estado HTTP en la ficha. Cuando el escenario carezca de cuerpo o termine sin respuesta, registra en la ficha el resultado observable.

### 4. README y criterios de aceptación

Redacta el `README.md` para Windows PowerShell. Incluye los requisitos, los parámetros con sus valores y las fichas de los escenarios soportados. Acompaña cada ficha con su comando de prueba manual y la comprobación del resultado esperado.

| Acción | Qué debe documentar el README |
|---|---|
| Compilar | `.\mvnw.cmd clean package` desde el módulo y la ruta efectiva del JAR. |
| Levantar | `java -jar` con el nombre y los argumentos reales del mock. Indica cómo confirmar que está listo. |
| Probar | Comandos `curl.exe` con las rutas, cabeceras, parámetros y archivos reales de cada escenario. Incluye `SOAPAction` cuando corresponda. |
| Detener | `Ctrl+C` en la ventana del servidor y comprobación de que el puerto se libera. |

La comprobación del mock es manual. El alcance de aceptación cubre que el JAR arranque, que cada escenario respete el contrato y que el README permita reproducir sus resultados. Pide a Codex verificar lo que permita el entorno y reportar los comandos ejecutados, los resultados, la ruta del JAR y los impedimentos concretos.
