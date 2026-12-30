<div align="center">

[![한국어](https://img.shields.io/badge/KR-%ED%95%9C%EA%B5%AD%EC%96%B4-2d333b?style=for-the-badge)](README.md)
[![English](https://img.shields.io/badge/EN-English-2d333b?style=for-the-badge)](README.en.md)
[![Español](https://img.shields.io/badge/ES-Espa%C3%B1ol-2fae9c?style=for-the-badge)](README.es.md)

# 🚘 Gen5W ccNC Home Theme (`88_ccNC_Theme`)

**Tema de inicio ccNC de nueva generación para Hyundai · Kia Gen5W (1920×720 y 8 pulgadas 1280×720) — Todos los modelos compatibles**

[![Apoyar con KakaoPay](https://img.shields.io/badge/%E2%98%95_Apoyar_con_KakaoPay-FFCD00?style=for-the-badge&logoColor=191919)](https://qr.kakaopay.com/FMm9YAeVZ)
[![Latest Release](https://img.shields.io/badge/Release-v1.0.207-2fae9c?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest)
[![USB Todo en Uno](https://img.shields.io/badge/%F0%9F%8E%81_USB_Todo_en_Uno-Make--K8--USB.bat-1f6feb?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Make-K8-USB.bat)
[![Guía con fotos](https://img.shields.io/badge/%F0%9F%93%B8_Gu%C3%ADa_con_fotos-INSTALL__ES.md-0969da?style=for-the-badge)](docs/INSTALL_ES.md)

</div>

> [!TIP]
> ### ☕ Apoya el desarrollo
> Este proyecto se desarrolla y distribuye como **software libre y gratuito**. Si te gusta el tema y quieres apoyar las actualizaciones continuas y pruebas en vehículo real, ¡puedes invitarme un café!  
> 👉 **[Apoyar con KakaoPay (`qr.kakaopay.com/FMm9YAeVZ`)](https://qr.kakaopay.com/FMm9YAeVZ)** *(Abre KakaoPay en móvil · Muestra código QR en PC)*  
> 🙏 **Patrocinadores de la cafetería**: 성남ll용갈 · 진해ll돌삐 · 평택ll쪼사코난컴돌 · 서산ll민 · 아산ll꼬뭉 · 경기광주ll해커 · 서울ll안성 · 서울ll서민  
> <sub>※ Las donaciones son un apoyo voluntario al desarrollo del tema de inicio. El módulo opcional de pantalla dividida HMG se distribuye de forma gratuita respetando las condiciones no comerciales del autor original `blackr` (`neev-c5g`).</sub>

<div align="center">

![Mapa 2D en inicio con ruta guiada por TBT](demo/v140_tbt_alert.png)

</div>

---

## 🆕 Novedades recientes en `main` (`1.0.229 → 1.0.241` · Dividido `1.0.94`)

> [!IMPORTANT]
> Es el **código fuente más reciente de `main`** (`1.0.241` · módulo dividido `1.0.94`). Los enlaces de descarga de abajo siguen siendo la versión oficial **`v1.0.207`** y se actualizarán junto con la app del móvil en la próxima versión oficial.

| 🎵 Música del móvil | 🎤 Letras sincronizadas |
| :---: | :---: |
| ![Media Bridge](demo/v229_bridge_browse.png) | ![Letras](demo/v229_bridge_lyrics.png) |
| **🗺️ Junto al navegador** | **💬 Notificaciones y respuesta rápida** |
| ![Letras en pantalla dividida](demo/v229_split_lyrics.png) | ![Respuesta rápida](demo/v229_notif_popup.png) |

- **Mejoras de Media Bridge (`1.0.230~1.0.241`)**: diseño vinilo LP en pantalla dividida con 9 colores automáticos según la portada, salto `±10 s`, animación vertical fluida al cambiar de página en pantalla dividida, apertura directa desde la tarjeta de medios del inicio y cambio estable BT↔Wi-Fi sin perder listas ni letras.
- **Transiciones y arranque más fluidos (`1.0.231~1.0.241`)**: restauración en 1 fotograma entre navegador con pantalla dividida e inicio, transición suave de arranque (`0.4 s`), deslizamiento unificado del inicio (`0.4 s`), precarga de widgets vecinos en HMG y panel rápido superior en ventana dedicada.
- **Compatibilidad EV6 (CVEV) y desinstalación limpia (`1.0.239~1.0.241`, dividido `1.0.94`)**: soporte de ventana dividida EV6 de 644 px, respaldo de lectura de clima/temperatura exterior, ventanas CAN-FD, eficiencia EV (`km/kWh`) y TPMS, y limpieza fiable de `journal.json` al desinstalar.

**Inicio rápido de Media Bridge** *(solo móviles Android)*
1. Empareja el móvil por Bluetooth con el coche, abre `88 미디어 브리지` y permite los 4 elementos de `필수 설정` (Ajustes necesarios).
2. Pulsa `차량 선택` (Elegir coche) → `연결 시작` (Conectar). La próxima vez se conectará automáticamente.
3. En el coche, toca directamente la **tarjeta de medios del inicio** (o pulsa `MEDIA` → `Media Bridge`).

> Estas pantallas y la [guía con fotos](docs/스마트폰미디어.md) están por ahora solo en coreano.
>
> ⚠️ Si instalaste la antigua app independiente `88 Media Bridge` (antes `ccNC Media Bridge`) en el coche, **elimínala primero**. Mientras siga instalada, el móvil no se conectará al tema.

---

## ⬇️ Descarga más fácil e instalación Todo en Uno (`v1.0.207` · Módulo dividido `1.0.91`)

Instala el tema de inicio + widgets divididos HMG integrados (`1.0.91`) + mapa 2D y aparcamientos de Corea **todo a la vez desde una sola memoria USB**.

> [!NOTE]
> ### ✅ Requisitos previos
> - **Necesario**: Vehículo Hyundai / Kia Gen5W con **`NEMESIS`** ya instalado.
> - **USB**: Memoria **FAT32 de 32GB o menos** recomendada *(el formateador de Windows no muestra FAT32 en memorias de 64GB+)*.
> - **Versión**: En `Releases` pueden aparecer versiones de prueba (`Pre-release`) arriba. Usa siempre los enlaces oficiales **`Latest` (`v1.0.207`)** de abajo.

### 👍 Opción 1. Creador USB en 1 clic (Solo Windows · Recomendado)
*(Usuarios de Mac / móvil OTG: descomprime directamente el ZIP `AllInOne` de la **Opción 2** en la raíz del USB.)*

1. 👉 [**Descargar `Make-K8-USB.bat`**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Make-K8-USB.bat)
2. Conecta una memoria **USB FAT32 (400MB+ libres)** a tu PC con Windows, haz **doble clic en `Make-K8-USB.bat`** y pulsa **`Y`**.
3. Con el coche en **P (Parking)**, conecta el USB → **NEMESIS → `Package Store` → `USB`** → instala **`88_ccNC_Theme`** → **apaga y vuelve a encender el vehículo (mantén el USB conectado si vas a copiar el mapa 2D)**!

> 📖 **¿Es tu primera instalación? Sigue la guía paso a paso con capturas**: [**📸 Guía de instalación con fotos (`docs/INSTALL_ES.md`)**](docs/INSTALL_ES.md)

### 📦 Opción 2. Descarga directa de archivos

| Archivo | Ideal para | Enlace directo |
|---|---|---|
| **`Make-K8-USB.bat`** | **Creador USB en 1 clic (Windows)** | [**Descargar**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Make-K8-USB.bat) |
| **`Gen5W-ccNC-AllInOne-NEMESIS-1.0.207-USB.zip`** | **Paquete Todo en Uno (Primera vez / Mac / Manual)** (Tema `1.0.207` + HMG Split `1.0.91` + Mapa 2D y aparcamientos, ~180MB — **extraer en la raíz del USB**) | [**Descargar**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Gen5W-ccNC-AllInOne-NEMESIS-1.0.207-USB.zip) |
| **`Gen5W-ccNC-Home-NEMESIS-1.0.207-USB.zip`** | **Solo actualización del tema** (incluye HMG Split `1.0.91`; conserva el mapa guardado) | [**Descargar**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Gen5W-ccNC-Home-NEMESIS-1.0.207-USB.zip) |
| **Última versión oficial (`Latest`)** | Enlace permanente | [**Releases · Latest**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest) |

<details>
<summary>🔧 Archivos avanzados / manuales (La mayoría solo necesita los paquetes de arriba)</summary>

> ⚠️ Instalar solo **`k8home-*.apk`** omite el servicio auxiliar (`k8home.keys`), la instalación automática de HMG Split y los datos del mapa 2D.

| Archivo | Uso | Enlace directo |
|---|---|---|
| **`k8home-1.0.207.apk`** | APK independiente para desarrolladores / pruebas ADB (`versionCode 436`) | [**Descargar**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/k8home-1.0.207.apk) |

</details>

---

## 🆕 Novedades desde `v1.0.167` (`v1.0.207` · Split `1.0.91`)

- **Deslizamiento 60fps nativo, panel de clima HWUI y transición rápida Inicio↔Navegación (`1.0.191~1.0.206`)**: Fluidez 60fps real, cero toques perdidos, retorno al inicio 2–4× más rápido y sin residuos de pantalla dividida (`Split 1.0.91`).
- **Banners ccNC superiores para avisos nativos (`1.0.178 · 1.0.187~1.0.200`)**: Asiento Ergo Motion, purificador de aire, túnel y asiento relajación unificados en banners superiores.
- **Mejoras en Apple CarPlay y Android Auto (`1.0.179~1.0.198`)**: Tarjeta CarPlay en inicio, avisos de canción en la parte superior y corrección de banners de llamada (`#38`).
- **Estado del vehículo EV/ICE/HEV (`1.0.179~1.0.207`)**: Batería EV (SOC%), consumo medio ICE, luz de freno instantánea en frenado regenerativo HEV (`ESC_03 DriverBraking` + presión hidráulica, `1.0.207`) y filtro de ruido en P (`1.0.181`).

## 📌 Novedades anteriores (`v1.0.141` → `v1.0.167`)

- **Presión de neumáticos 1.8× más grande y consumo medio corregido (`1.0.163` · `1.0.167`)**: Insignias ampliadas (`50×38 → 66×58`, números `20 → 36`), alerta naranja completa por baja presión y lectura TPMS/consumo híbrido corregida.
- **Nuevo tema `Initial D Manga` (`1.0.161`)**: Tema nocturno con tacómetro 4A-GE y marcador AE86.
- **Ruta ADAS directa, aparcamientos y protección de mapa tras actualizar (`1.0.144` · `1.0.162` · `1.0.167`)**: Reconstruye la ruta oficial desde `VIT_KOR_ADAS.hafaip` y evita la pérdida de permisos de almacenamiento al actualizar.
- **Transición sincronizada en 3 partes para pantalla dividida HMG (`1.0.75`)**: Barra inferior, barra lateral de clima y panel dividido HMG entran y salen juntos sin residuos.
- **Bloqueo de avisos de Android Auto/CarPlay y traducciones completas al español (`1.0.160` · `1.0.165`)**.

---

## 🌟 Novedades anteriores (`v1.0.17` → `v1.0.141`)

Renovación integral desde `v1.0.17`: **Mapa 2D propio en inicio · Ruta guiada por TBT · Paletas 2D por tema · Widgets de pantalla dividida HMG · Barra lateral de clima · Skins ccNC de sistema · Soporte para pantallas de 8 pulgadas · USB Todo en Uno**. *(Capturas tomadas en emulador de unidad Android 4.4.)*

### 1. 🗺️ Mapa 2D propio en inicio · Mapa sin conexión · Ruta guiada por TBT nativo
Dibuja un **mapa 2D estilo ccNC orientado al sentido de marcha** directamente en la tarjeta de inicio en lugar del widget 3D de fábrica. *(El paquete de mapa sin conexión cubre actualmente Corea del Sur; los vehículos internacionales pueden seguir usando el widget de mapa nativo con todas las demás funciones intactas.)*
- **Mapa 2D sin conexión (`k8map2d.pack`)**: Combina carreteras, edificios y costas de OpenStreetMap con nombres de comercios del portal público de datos para etiquetas nítidas sin internet. Pulsa el pequeño botón `ⓘ` abajo a la derecha para ver la atribución.
- **Motor unificado de ruta TBT `(node, k)` (`1.0.140`)**: Combina el destino del navegador nativo con las 5 próximas maniobras TBT (tipo de giro, distancia, ángulo de entrada `inAngle` y nombre de vía) para mantener la línea de ruta continua, flechas de giro y marcas de avance incluso en rutas alternativas, vías divididas y salidas de estacionamiento, bloqueando automáticamente predicciones contradictorias.
- **Tarjeta de giro `0.62h` · Texto deslizante · Alertas de radar · Botón de escala**: Desplazamiento automático para nombres largos, alertas de velocidad CAN/radares/zonas escolares/resaltos a la izquierda, botón de escala `AUTO / 50m / 100m` y guía de carriles centrada abajo.

| Mapa 2D + giro a la izquierda guiado por TBT (reproducción real) | Mapa 2D Gwanghwamun + edificios + alertas + tarjeta TBT `0.62h` |
| :---: | :---: |
| ![Mapa 2D giro a la izquierda](demo/v140_map2d_route.png) | ![Mapa 2D alertas y TBT](demo/v140_tbt_alert.png) |

---

### 2. 🎨 Paletas de mapa 2D por tema · Marcadores propios · Pin de destino
El tema seleccionado (ccNC predeterminado · Navidad · Capibara 2D · Gato Naranja 2D · CityPop Drive) y el modo Día/Noche cambian automáticamente los **colores del mapa 2D, el color de la ruta, el icono de tu coche (p. ej., trineo de Santa) y el pin de destino**.

| Mapa 2D Navidad de día (trineo · ruta roja) | Mapa 2D CityPop de noche (ruta magenta neón · marcador propio) |
| :---: | :---: |
| ![Mapa 2D Navidad](demo/v140_map2d_theme_xmas.png) | ![Mapa 2D CityPop](demo/v140_map2d_theme_citypop.png) |

---

### 3. 🧩 Widgets de pantalla dividida HMG y app dedicada `Split Widgets` (`1.0.69`)
> **Crédito de origen**: Este módulo opcional de pantalla dividida HMG es una derivación gratuita y no comercial basada en [New Generation Theme for 5W](https://github.com/neev-c5g/new-gen-theme-for-5w) y [Custom Split Widgets for 5W](https://github.com/neev-c5g/custom-split-widgets-5w) de **`blackr` (`neev-c5g`)**, adaptada para funcionar en armonía con este tema ccNC Gen5W.

- **Widgets personalizados en la pantalla dividida del navegador**: Alterna sin fin entre **My Drive** (velocímetro, fuerza G lateral, acelerador, suspensión/dirección/motor), **Estado del vehículo** (puertas, ventanas, techo solar, maletero, combustible e indicadores), **Multimedia** (carátula y letras), **Reloj** (analógico/digital), **Híbrido** y apps externas compatibles con el SDK.
- **App dedicada de ajustes de widgets divididos (`1.0.5-k8`)**: Activa o desactiva widgets, esquinas redondeadas, botón de pantalla nativa, estilo de reloj y ordena los widgets fácilmente con `Añadir`/`Quitar`, flechas o arrastrando. *(En `1.0.69` se ocultaron los elementos no verificados de calefacción/ventilación en pantalla dividida; los controles de asientos siguen disponibles en el panel de clima deslizable y la barra lateral de clima.)*
- **Ocultación automática en NEMESIS**: Al entrar en NEMESIS Manager, el panel dividido y el tirador pasan a ser transparentes para no interferir con los toques, restaurándose al salir.

| Widgets divididos My Drive y Estado del vehículo | App dedicada de ajustes de widgets (`1.0.5-k8`) |
| :---: | :---: |
| ![Widgets My Drive y Estado](demo/v140_split_widgets.png) | ![App ajustes pantalla dividida](demo/v140_split_settings.png) |

---

### 4. ❄️ Barra lateral derecha de clima (`94px`) exclusiva para pantalla dividida
Aparece en el extremo derecho **únicamente cuando la pantalla dividida del navegador está abierta**.
- Controla temperatura conductor/pasajero, intensidad/dirección del aire, `AUTO` (3 niveles), `A/C`, asientos calefactables/ventilados (naranja/celeste) y volante calefactable sin tapar el mapa.
- Sincroniza el ancho de la barra inferior (`1920px ↔ 1826px`) y de la tarjeta dividida (`522px`, etc.) desde el primer fotograma, permite abrir/cerrar deslizando junto a la barra y se mantiene visible durante llamadas entrantes.

![Barra lateral derecha de clima y alineación de barra inferior](demo/v140_side_climate.png)

---

### 5. 🔔 Skins ccNC unificados (Notificaciones · Volumen · Voz · CarPlay/AA)
Con el módulo dividido HMG instalado, las ventanas nativas antiguas adoptan un **diseño ccNC uniforme (con cambio automático Día/Noche)**:
- **Banners superiores**: Memoria de asiento, conexión CarPlay / Android Auto, Bluetooth, ventilación inteligente, cámara integrada y purificador de aire sin superponerse al reloj.
- **Barra de volumen · Superposición de voz · Llamada entrante**: Estilo ccNC unificado para volumen de multimedia/navegación/llamada, reconocimiento de voz y llamadas, bloqueando avisos multimedia duplicados.

![Skins ccNC de notificaciones, volumen, voz y CarPlay](demo/v140_ccnc_overlays.png)

---

### 6. 📐 Soporte para pantallas de 8 pulgadas (`1280×720`, 16:9) y forma de tarjetas
- **Compatibilidad 8 pulgadas 16:9 Gen5W** *(ej. Hyundai Venue)*: Aplica automáticamente inicio de 2 tarjetas (mapa 3 : multimedia 2), cuadrícula de 4 columnas en Todas las apps, tipografía consistente y escalado 16:9 para Centro multimedia, barra inferior, volumen y Control rápido. *(Las pantallas panorámicas de 1920×720 no sufren cambios.)*
- **Forma de tarjeta (`Diseño de pantalla › Ajustes de tema`)**: Elige entre **Kia (esquina biselada) / Kia (sin borde) / Hyundai (esquinas redondeadas)**.

![Inicio de 2 tarjetas y Centro multimedia en 8 pulgadas 16:9](demo/v140_8inch.png)

---

### 7. 🎁 USB Todo en Uno (`Make-K8-USB.bat`)
Combina el tema + widgets divididos HMG opcionales + paquete de mapa 2D en un único catálogo `NEMESIS.data` para crear el USB con un solo doble clic. Consulta la [**📸 Guía de instalación con fotos (`docs/INSTALL_ES.md`)**](docs/INSTALL_ES.md).

---

## 🔧 Correcciones y optimizaciones (`v1.0.17` → `v1.0.141`)

- **Mapa 2D en inicio y rutas**
  - Metadatos v3 del mapa (enlaces `F_LINK`, carriles, restricciones de giro), caché LRU exclusiva de vías y renderizado sin asignaciones para minimizar CPU/GC en KitKat
  - Motor unificado `(node, k)` guiado por TBT que corrige cortes en rutas alternativas, vías divididas y salidas de parking, bloqueando predicciones erróneas
  - Conserva la ruta previa al desviarse, recorta el tramo recorrido cada 4m, corrige etiquetas de edificios cortadas/duplicadas/superpuestas, estabiliza el ajuste visual a la vía y corrige cachés antiguos de distancia restante
- **Pantalla dividida HMG · Barra inferior · Barra lateral de clima**
  - Restauradas las 3 formas de cerrar pantalla dividida (tirador, deslizar tarjeta, deslizar barra de clima) y prevenido el cierre automático no deseado
  - Optimizada la fluidez al abrir/cerrar, sincronización del ancho desde el primer fotograma (`522/540/616px`) y fundido simultáneo Inicio↔Navegación
  - Eliminado tinte verdoso RGB565 en My Drive y Estado del vehículo, alineación vertical de `g`/`%` y ajuste de márgenes y zonas táctiles en 522/540px
  - Corregida la proporción `0.951×` entre reproducción y tarjeta dividida, restaurada la barra inferior en vista previa de destino (`Map_Preview`), barra lateral de clima mantenida durante llamadas y posición de banners (`y=24`)
  - Ocultados los elementos no verificados de calefacción/ventilación en pantalla dividida en `CustomSplit-k8` (`1.0.5-k8`) y módulo `1.0.69`
- **Multimedia · Carátulas · Integración con el vehículo**
  - Evitada la desaparición de carátulas al volver a Inicio (caché de 6 canciones recientes) y mejorada la calidad de portadas BT/Streaming/CarPlay/AA/USB (`ARGB_8888`, JPEG 92)
  - Corregido el bloqueo de metadatos al pasar canción en CarPlay, evitado el reinicio al fallar cambio de pestaña y mejorado el cambio de pista desde la barra inferior
  - Corregido el valor de clima `HI` mostrado como `"--"` (normalización `drTempC=141.0`), añadido soporte para botón físico `SETUP` y restaurado el pitido de retroceso en esquina sobre apps nativas
  - Carga escalonada al arrancar, reducción de privilegios del helper `root → uid system / gid log(1007)` para leer logs ExSL del navegador nativo tras reiniciar el coche y exportación ampliada de registros USB

---

## 🚘 Vehículos compatibles — Todos los modelos Gen5W

> **Compatible con todos los vehículos Hyundai · Kia Gen5W estándar (1920×720 panorámica y 8 pulgadas 1280×720, Android 4.4 / API 19).**

- **Todos los modelos**: K8, Grandeur/Azera, Sorento, Carnival, Sportage, Tucson, Elantra/Avante (incluido N), Sonata, Santa Fe, Venue (8 pulgadas), IONIQ 5, EV6 y **cualquier vehículo Hyundai · Kia Gen5W compatible con NEMESIS Manager**.
- **Todas las motorizaciones**: Gasolina, diésel, híbrido (HEV) y eléctrico (EV).
- **Adaptación automática**: Asientos ventilados/calefactables, volante calefactable, clima y flujo híbrido **se ocultan automáticamente si tu vehículo no equipa esas opciones**.

---

## 📖 Guía rápida de uso

> [!TIP]
> **Las 3 funciones clave que más se pasan por alto**
> 1. **Mantén pulsado un mosaico** → arrastra para reordenar · **oculta** apps sin uso · **recupera** mosaicos ocultos
> 2. **Mosaico `Añadir acceso directo`** → fija **cualquier app NEMESIS instalada** en el menú de apps *(hasta 20)*
> 3. **Desliza hacia arriba desde abajo** → abre el **panel de Clima y Asientos** desde Inicio o Navegación

| Gesto / Botón | Acción |
|---|---|
| **Deslizar hacia abajo desde arriba** (Inicio / Mapa) | Abre **⚡ Control rápido** (pulsación larga en `Wi-Fi` abre ajustes Wi-Fi · brillo · vol. navi · nota de voz) |
| **Deslizar hacia arriba desde abajo** (Inicio / Barra) | Abre **❄️ Panel de Clima y Asientos** (temperatura · ventilador · `AUTO/A/C/SYNC` · `FRONT/REAR` · asientos · volante) |
| **Mantener pulsado un mosaico (1 s)** | **Modo edición** (reordenar arrastrando · ocultar · mostrar ocultos) |
| **Botón físico Favorito (`☆`)** | Toque corto: `Tema ccNC` / Largo: `Inicio 5W nativo` *(activo por defecto)* |
| **Botón físico `MEDIA`** | Toque corto: `Centro multimedia ccNC` / Largo: `Media 5W nativo` *(activo por defecto)* |
| **Botón físico `SETUP`** | Abre Ajustes ccNC / Ajustes 5W nativos |
| **Botón `≡` en barra de navegación** | Abre el menú nativo del mapa (Ruta · Cercanos · Guardar · Compartir · Tráfico · Apagar pantalla) |
| **Guardar registro de diagnóstico en USB** | Conecta USB → `Ajustes › Ajustes de tema ccNC › Avanzado › Guardar registros en USB` |

---

## 🎨 Galería de temas

En `Diseño de pantalla › Ajustes de tema`, elige libremente entre **ccNC Oscuro/Día · Azul 5W de fábrica · Marco digital** y **4 temas ilustrados (Día y Noche)**.

### 1. ccNC Oscuro y Fondo Azul 5W
| ccNC Oscuro | Fondo Azul 5W |
| :---: | :---: |
| ![ccNC Oscuro](demo/home_dark.png) | ![Fondo Azul 5W](demo/home_blue.png) |

### 2. Tema Navidad (Azul marino invernal · Dorado champán / Blanca Navidad de día)
| Noche | Día |
| :---: | :---: |
| ![Navidad Noche](demo/theme_christmas_night.png) | ![Navidad Día](demo/theme_christmas_day.png) |

### 3. Tema Capibara 2D (Noche cacao · Crema dorada)
| Noche | Día |
| :---: | :---: |
| ![Capibara Noche](demo/theme_capybara_night.png) | ![Capibara Día](demo/theme_capybara_day.png) |

### 4. Tema Gato Naranja 2D (Púrpura medianoche · Luz de luna dorada)
| Noche | Día |
| :---: | :---: |
| ![Gato Naranja Noche](demo/theme_cheesecat_night.png) | ![Gato Naranja Día](demo/theme_cheesecat_day.png) |

### 5. Tema CityPop Drive (Violeta medianoche · Magenta rosa y cian)
| Noche | Día |
| :---: | :---: |
| ![CityPop Noche](demo/theme_citypop_night.png) | ![CityPop Día](demo/theme_citypop_day.png) |

---

## 🌐 Soporte multilingüe (한국어 · English · Español)

Cambia al instante entre **한국어 · English · Español** en `Diseño de pantalla › Ajustes de tema › Idioma`: se actualizan al mismo tiempo Inicio, barra inferior de navegación, panel multimedia, pantalla dividida y clima.

| English | Español |
| :---: | :---: |
| ![Inicio en inglés](demo/home_en.png) | ![Inicio en español](demo/home_es.png) |

---

## 📜 Créditos y licencias

- **Módulo de widgets de pantalla dividida HMG (`1.0.69` · Opcional)**
  - Autor original: **`blackr` (`neev-c5g`)**
  - Proyectos originales:
    - [New Generation Theme for 5W (`https://github.com/neev-c5g/new-gen-theme-for-5w`)](https://github.com/neev-c5g/new-gen-theme-for-5w)
    - [Custom Split Widgets for 5W (`https://github.com/neev-c5g/custom-split-widgets-5w`)](https://github.com/neev-c5g/custom-split-widgets-5w)
  - `tools/k8_split/` y el paquete opcional de widgets divididos se modifican y distribuyen gratuitamente bajo las condiciones originales de **derivación no comercial y mención de enlace de origen** para compatibilidad con este tema ccNC Gen5W.
  - Entorno de hooks HMG: [HMG-API (`https://github.com/Open-HMG/HMG-API`)](https://github.com/Open-HMG/HMG-API)
- **Datos del mapa 2D sin conexión (`k8map2d.pack`)**
  - Vías, edificios y topónimos: **© OpenStreetMap contributors** ([openstreetmap.org/copyright](https://www.openstreetmap.org/copyright)), bajo licencia [Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/)
  - Costas (polígonos de agua): OSM water polygons ([osmdata.openstreetmap.de](https://osmdata.openstreetmap.de))
  - Nombres comerciales de Corea: Portal Público de Datos de Corea (uso público sin restricciones)

---

## 🛠 Compilación y avisos

```bash
python build.py --sdk "<Ruta_Android_SDK>" --jdk "<Ruta_JDK>" --output "build/k8home-1.0.141.apk"
python tools/build_nemesis.py --home-apk "build/k8home-1.0.141.apk" --jdk "<Ruta_JDK>" --out "deliverables/검수전"
```

- **Notas conocidas**: Tras instalar una actualización, al pulsar Inicio por primera vez puede aparecer "Seleccionar aplicación de inicio": elige `88_ccNC_Theme → Siempre`. Como `CustomSplit-k8` (`1.0.5-k8`) usa una firma distinta al `kr.blackr.customsplit` original, desinstala primero la versión original si la tenías instalada.
- **Aviso**: Proyecto comunitario independiente que funciona como módulo NEMESIS sobre el sistema de fábrica del vehículo. Su instalación y uso corren por tu cuenta y riesgo; desinstalarlo desde NEMESIS Manager restaura por completo el sistema original.
