# Control Remoto

Aplicación Android para encontrar televisores Android TV / Google TV en la red local, emparejarse con el código que muestra el televisor y controlarlos desde el teléfono o una tablet.

## Alcance actual

- Busca dispositivos que anuncian el servicio Android TV Remote v2.
- Identifica los televisores por nombre anunciado y dirección IP; permite actualizar la búsqueda.
- Empareja mediante el código hexadecimal de seis caracteres que aparece en la pantalla.
- Incluye navegación, inicio, atrás, encendido, volumen y silencio.
- Guarda el último televisor emparejado y su certificado para conexiones posteriores.

El televisor debe tener **Android TV Remote Service** habilitado y ambos dispositivos deben estar en la misma red Wi-Fi. La compatibilidad con Samsung, LG y otros sistemas de TV no está incluida en esta primera versión.

Versión actual: **1.9**. Incluye un control adaptable a la pantalla, selector de televisores detectados y conexión segura persistente.

## Compilar

Requisitos: JDK 17 y Android SDK con la plataforma 36.

En Windows, desde la carpeta del proyecto:

```powershell
.\gradlew.bat assembleDebug
```

El APK de depuración se genera en `app/build/outputs/apk/debug/app-debug.apk`.

Para ejecutar las pruebas unitarias y las comprobaciones de Android:

```powershell
.\gradlew.bat testDebugUnitTest lintDebug
```

## Instalar y probar en un celular Android

1. Compila el APK con el comando anterior, o descarga una versión publicada en la sección **Releases** de GitHub cuando esté disponible.
2. Copia el APK al teléfono por USB (modo de transferencia de archivos), o envíatelo a través de Drive.
3. En el teléfono, abre **Archivos > Descargas**, toca `app-debug.apk` y confirma **Instalar** o **Actualizar**. Si Android lo solicita, permite temporalmente instalar aplicaciones desde esa aplicación (Archivos o el navegador que usaste).
4. Conecta el celular y el televisor a la misma red Wi-Fi, abre **Control Remoto**, elige el televisor y escribe el código que aparece en la pantalla.

No hace falta activar opciones de desarrollador. Es una versión de prueba instalada fuera de Play Store; Android puede mostrar una advertencia al instalarla.

## Conectar un televisor

1. Conecta el teléfono y el televisor a la misma red Wi-Fi.
2. Abre Control Remoto y elige el televisor encontrado.
3. Ingresa los seis caracteres que muestra la pantalla del televisor.
4. Usa el control en pantalla.

Si no aparece el televisor, verifica que el router no tenga aislamiento entre dispositivos y que Android TV Remote Service esté disponible en el televisor.
