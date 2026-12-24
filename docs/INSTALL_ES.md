[한국어](한방설치.md) · [English](INSTALL_EN.md) · [Español](INSTALL_ES.md)

# 🚗 Gen5W ccNC Home Theme — Guía de instalación USB Todo en Uno

> Instala el **Tema de inicio + Widgets divididos HMG opcionales + Mapa 2D de Corea** desde **una sola memoria USB**.
> Las capturas se tomaron en un emulador Android 4.4; la pantalla real del coche se ve exactamente igual.

**Qué necesitas**: 1 memoria USB (400MB+ libres en formato **FAT32**), PC con Windows

---

## Opción A. Creador USB en 1 clic (Lo más fácil 👍)

1. Descarga **`Make-K8-USB.bat`** desde la [Última versión oficial (Releases · Latest)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest).
2. Conecta tu memoria USB FAT32 a la PC con Windows.
3. Haz **doble clic en `Make-K8-USB.bat`** → escribe **`Y`** cuando lo pida → espera a que termine (descarga ~169MB automáticamente y prepara el USB).

> [!TIP]
> Si aparece el aviso azul de Windows ("Windows protegió su PC"), haz clic en **Más información → Ejecutar de todas formas**.  
> Si ya descargaste `Gen5W-ccNC-AllInOne-...zip` en la misma carpeta, lo usará directamente sin volver a descargar.  
> Si tu USB ya tenía un `NEMESIS.data`, se guarda automáticamente como respaldo `NEMESIS.data.bak-fecha`.

## Opción B. Descomprimir manualmente

1. Descarga **`Gen5W-ccNC-AllInOne-NEMESIS-<versión>-USB.zip`** de la última versión. *(Fuera de Corea del Sur, si no necesitas el mapa 2D de Corea, puedes usar el paquete más ligero `Gen5W-ccNC-Home-NEMESIS-<versión>-USB.zip`.)*
2. Descomprime directamente en la **raíz del USB** (no dentro de una subcarpeta). Al abrir el USB debe verse así:

![Estructura raíz del USB](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-01-usb.png)

> [!IMPORTANT]
> El USB debe estar en formato **FAT32** para que el coche lo reconozca (clic derecho en el USB → Propiedades → Sistema de archivos).

---

## Instalación en el vehículo

**② Pon la palanca en P (Parking), conecta el USB y abre NEMESIS → `Package Store`**

![Package Store](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-02-package-store.png)

**③ Pulsa `USB` arriba — aparecerán dos elementos. Instálalos en orden de arriba hacia abajo:**

![Lista USB](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-03-usb-list.png)

| Nombre | ¿Qué es? | ¿Instalar? |
| --- | --- | --- |
| `88_ccNC_Theme` | Tema de inicio ccNC principal | **Obligatorio** |
| (automático) Widgets divididos HMG | En coches con HMG-API 1.0.2+ se instalan junto con el tema (1.0.155+) | Nada que hacer |

**④ Apaga y vuelve a encender el vehículo por completo** *(espera a que inicie todo el sistema)*

> Si el inicio no cambia solo: NEMESIS → My Packages → `88_ccNC_Theme` → **Launch**

**⑤ *(Solo mapa 2D de Corea — opcional)* Abre Ajustes → `Ajustes de tema ccNC`**

![Ajustes](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-04-settings.png)

**⑥ Pulsa `Tarjeta de inicio` → ⑦ Activa `Mapa 2D en inicio` una sola vez**

![Activar mapa 2D](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-05-map-toggle.png)

> **Mapa de inicio en 1.0.141**
>
> Si usabas el mapa 2D de Corea en la versión 1.0.140 o anterior, actualiza una vez con el **USB todo en uno**. Déjalo conectado hasta ver **공용 저장 완료** (guardado en el almacenamiento compartido). Después puedes actualizar solo el tema.
>
> Al desinstalar `88_ccNC_Theme` desde NEMESIS se elimina también el mapa de inicio compartido. Si quitas solo el APK, el mapa permanece. El mapa de fábrica y el original del USB se conservan.

> [!WARNING]
> Solo la primera vez tarda **1–2 minutos** en copiar el mapa del USB a la memoria del vehículo. **No retires el USB hasta que termine.**  
> Cuando finalice, puedes retirar el USB y el mapa seguirá funcionando sin conexión. *(Fuera de Corea del Sur, déjalo desactivado para usar el mapa nativo en tiempo real.)*

**¡Listo! 🎉 Tu pantalla de inicio ccNC ya está activa**

![Listo](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-06-done.png)

---

## Preguntas frecuentes

- **No aparece nada en la pestaña `USB`** → Comprueba que `NEMESIS.data` esté directamente en la raíz y que el USB sea **FAT32**.
- **Tengo HMG-API, ¿qué más hago?** → Nada. Al instalar el tema también se instalan los widgets, se crea el mapa HMG de este coche y se comprueba (1–2 minutos la primera vez; no apague el contacto) y luego reinicie. Si instaló HMG-API después, instale el tema otra vez.
- **Dice que faltan datos del mapa 2D** → Verifica que exista `K8Home\map2d\k8map2d.pack` en el USB e inténtalo de nuevo con el USB conectado.
- **Si ocurre algún problema** → Conecta un USB → `Ajustes › Ajustes de tema ccNC › Avanzado › Guardar registros en USB` y comparte el archivo `K8-ccNC-log-…txt`.
