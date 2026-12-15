<p align="center">
  <img src="assets/wolfrium-banner.png" alt="Wolfrium — Beta disponible" width="100%">
</p>

<p align="center">
  <img src="assets/wolfrium-logo.png" alt="Logo de Wolfrium" width="120">
</p>

<h1 align="center">Wolfrium</h1>

<p align="center">
  Juegos de <b>WOLF RPG Editor</b> en Android, de forma nativa.<br>
  Sin emular Windows, sin contenedores, sin configurar nada.
</p>

<p align="center">
  <img alt="Estado" src="https://img.shields.io/badge/estado-beta-orange">
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="WOLF 1 y 2" src="https://img.shields.io/badge/WOLF%201%20y%202-mejor%20soporte-green">
  <img alt="WOLF 3" src="https://img.shields.io/badge/WOLF%203-en%20desarrollo-yellow">
</p>

---

## ¿Qué es?

Wolfrium es un motor escrito desde cero en Java para Android que lee los datos de un juego WOLF RPG (mapas, base de datos, eventos comunes, imágenes, sonido) y lo ejecuta directamente en el móvil. Abres la carpeta del juego, Wolfrium la importa a tu biblioteca y a jugar.

## Compatibilidad

| Versión de WOLF RPG Editor | Estado |
|---|---|
| **WOLF 1.x** | 🟢 Mejor soporte: muchos juegos se juegan bien, aunque todavía puede haber errores |
| **WOLF 2.x** | 🟢 Mejor soporte: muchos juegos se juegan bien, aunque todavía puede haber errores |
| **WOLF 3.x** (incluido Pro) | 🚧 En desarrollo: algunos juegos arrancan y se juegan, pero hay más diferencias |

Cada comportamiento del motor se compara con el `Game.exe` original de PC. Aun así, todavía es una beta: si un juego hace algo distinto que en PC, es un error que hay que corregir.

## ¿Por qué no Winlator?

Winlator (y apps parecidas) ejecutan el `Game.exe` de Windows dentro de un Windows emulado. Funciona en algunos casos, pero cuesta:

| | **Wolfrium** | **Winlator** |
|---|---|---|
| Hasta llegar al título | Segundos | Más de un minuto, tras instalar Windows y crear un contenedor |
| Controles | Botones táctiles pensados para WOLF | La pantalla hace de ratón; en WOLF muchas teclas (confirmar, cancelar) no llegan al juego |
| Memoria | Una app normal | Windows entero emulado; deja el móvil casi sin RAM |
| GPU | Cualquier Android | Bien en Adreno; problemas frecuentes en Mali |
| Nombres en japonés | Sin problema, lee los datos directamente | La versión oficial no los soporta: texto roto o el juego no arranca |
| Configuración | Ninguna | Drivers, contenedores, perfiles de controles… |
| Rendimiento | ~60 fps en juegos pesados de WOLF 3 en gama media | Depende de la emulación x86 |

## Funciones

- Biblioteca de juegos con portadas.
- Importa carpetas de juegos ya descomprimidas, incluidos archivos `.wolf` cifrados.
- Partidas guardadas compatibles con el sistema de guardado del juego.
- Mando táctil configurable y soporte de teclado.
- Escalado a pantalla completa con composición a la resolución original del juego.

## Requisitos

- Android 8.0 o superior.
- Los archivos del juego (Wolfrium no incluye juegos).

## Compilar

Desde la carpeta `android/` con JDK 17, Gradle 8.14 y el SDK de Android:

```powershell
gradle :launcher:assembleRelease
```

El APK queda en `android/launcher/build/outputs/apk/release/`.

## Estructura

| Carpeta | Contenido |
|---|---|
| `android/app` | El motor (intérprete de eventos, mapas, imágenes, audio) |
| `android/launcher` | La app Wolfrium: biblioteca, importación y ajustes |
| `android/ui-web` | Interfaz de la biblioteca |
| `android/engine-assets` | Fuentes e interfaz que se empaquetan en la app |

## Licencia

© 2026 JeremyDaaxel. Todos los derechos reservados.
WOLF RPG Editor es de SilverSecond / SmokingWOLF. Wolfrium no está afiliado a ellos y no distribuye ningún juego.
