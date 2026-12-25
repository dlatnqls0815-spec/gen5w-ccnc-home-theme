package io.github.k8home;

import android.content.Context;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.0.165: 자바로 그리는 배너·알림(토스트)의 영어·스페인어. 웹 화면은 assets/i18n.js 가 맡는다.
 * 원문은 한국어 그대로 두고 보여 줄 때만 옮긴다. 모르는 문구는 그대로 돌려준다(이름·곡 제목이 바뀌지 않게).
 */
final class UiText {
    private UiText() { }

    /** {한국어, 영어, 스페인어} */
    private static final String[][] TEXT = {
        {"전화 거는 중", "Calling", "Llamando"},
        {"통화 진행 중", "On call", "En llamada"},
        {"통화 전환 중", "Switching call", "Cambiando llamada"},
        {"통화 보류", "On hold", "En espera"},
        {"전화 수신 중", "Incoming call", "Llamada entrante"},
        {"수신 통화 대기", "Call waiting", "Llamada en espera"},
        {"전화 통화", "Phone call", "Llamada"},
        {"블루투스", "Bluetooth", "Bluetooth"},
        {"받기", "Answer", "Sí"},
        {"끊기", "End", "Fin"},
        {"수신", "Answer", "Contestar"},
        {"거절", "Decline", "No"},
        {"통화 종료", "End call", "Colgar"},
        {"통화 화면", "Open call", "Ver llamada"},
        {"말씀해 주세요", "Speak now", "Hable ahora"},
        {"음성을 인식하지 못했습니다", "Couldn't understand", "No se entendió"},
        {"순정 음성 메모를 열 수 없습니다.", "Can't open stock Voice Memo.", "No se puede abrir la nota de voz original."},
        {"미디어 음량을 사용할 수 없습니다.", "Media volume is unavailable.", "Volumen multimedia no disponible."},
        {"이 기기에서 미디어 음량을 변경할 수 없습니다.", "Can't change media volume on this unit.", "No se puede cambiar el volumen multimedia."},
        {"순정 사운드 모드를 변경할 수 없습니다.", "Can't change the stock sound mode.", "No se puede cambiar el modo de sonido original."},
        {"이 기기에 사진 선택 앱이 없습니다.", "No photo picker on this unit.", "No hay app para elegir fotos."},
        {"사진을 불러올 수 없습니다.", "Can't load the photo.", "No se puede cargar la foto."},
        {"이 기기에서 전화 걸기 화면을 열 수 없습니다.", "Can't open the dialer.", "No se puede abrir el marcador."},
        {"이 주파수로 맞출 수 없습니다.", "Can't tune to this frequency.", "No se puede sintonizar esta frecuencia."},
        {"사운드 직접 변경 스위치가 꺼져 있습니다.", "Direct sound control is off.", "El control directo de sonido está desactivado."},
        {"바로가기 앱을 열 수 없습니다. 삭제 후 다시 등록해 주세요.", "Can't open the shortcut app. Delete it and add it again.", "No se puede abrir el acceso. Elimínelo y añádalo de nuevo."},
        {"이 차에서 해당 순정 앱을 열 수 없습니다.", "Can't open that stock app in this car.", "No se puede abrir esa app original en este coche."},
        {"이 기기에서 순정 메시지 화면을 열 수 없습니다.", "Can't open stock Messages.", "No se pueden abrir los mensajes originales."},
        {"이 기기에서 순정 전화 화면을 열 수 없습니다.", "Can't open stock Phone.", "No se puede abrir el teléfono original."},
        {"순정 플레이어를 열 수 없습니다.", "Can't open the stock player.", "No se puede abrir el reproductor original."},
        {"시동 후 자동 실행을 켰습니다.", "Auto launch on boot is on.", "Inicio automático activado."},
        {"시동 후 자동 실행을 껐습니다.", "Auto launch on boot is off.", "Inicio automático desactivado."},
        {"확장팩 설정을 열 수 없습니다.", "Can't open extension settings.", "No se pueden abrir los ajustes de la extensión."},
        {"테마에서 지도를 열면 하단바 시험이 시작됩니다.", "The bottom bar starts when you open the map from the theme.", "La barra inferior aparece al abrir el mapa desde el tema."},
        {"순정 하단줄을 사용합니다.", "Using the stock bottom bar.", "Se usa la barra original."},
        {"직접 그린 2D 지도를 시험합니다.", "Using the 2D home map (beta).", "Se usa el mapa 2D (beta)."},
        {"순정 홈 지도를 사용합니다.", "Using the stock home map.", "Se usa el mapa original."},
        {"순정 화면에도 하단 버튼을 띄웁니다.", "Bottom buttons also appear on stock screens.", "Los botones inferiores también aparecen en pantallas originales."},
        {"순정 화면의 하단 버튼을 껐습니다.", "Bottom buttons on stock screens are off.", "Botones inferiores desactivados en pantallas originales."},
        {"순정 설정은 읽기만 합니다. 바꾸려면 순정 설정 화면을 여세요.", "Stock settings are read-only here. Open stock Settings to change them.", "Los ajustes originales son solo de lectura. Cámbielos en la pantalla original."},
        {"퀵 컨트롤에서 내비 안내 음량·효과음 음량을 바로 바꿉니다.", "Quick Control changes guidance and effect volume directly.", "El control rápido cambia el volumen de guía y efectos."},
        {"퀵 컨트롤의 안내 음량은 순정 사운드 설정에서 바꿉니다.", "Guidance volume is changed in stock Sound settings.", "El volumen de guía se cambia en el sonido original."},
        {"퀵 컨트롤(화면 끄기·밝기·안내 음량·음성 메모·후석 취침)을 5W 순정 기능으로 직접 제어합니다.", "Quick Control now controls stock functions directly.", "El control rápido maneja directamente las funciones originales."},
        {"퀵 컨트롤 직접 제어를 껐습니다. 누르면 해당 순정 화면으로 이동합니다.", "Direct Quick Control is off. Buttons open the stock screens.", "Control directo desactivado. Los botones abren las pantallas originales."},
        {"순정 내비에서 하단바를 늘 보입니다. 지도를 누르면 나오는 단추는 하단바에 나옵니다.", "The bottom bar always stays on the stock map. Map buttons appear in the bar.", "La barra siempre se ve en el mapa original. Sus botones aparecen en la barra."},
        {"지도를 누르면 하단바를 잠깐 내리고 순정 하단줄을 보입니다.", "Tapping the map briefly shows the stock bottom bar.", "Al tocar el mapa se muestra un momento la barra original."},
        {"분할화면 열림 시 우측 공조바(94px)를 표시하고 하단바 비율을 전환합니다.", "Shows the climate rail when the split screen opens and resizes the bar.", "Muestra la barra de clima al abrir la pantalla dividida y ajusta la barra."},
        {"HMG 공조바 연동: 하단바 나우플레이바와 분할 경계(1280px)만 맞춥니다.", "HMG climate rail: only aligns the bar with the split edge.", "Barra de clima HMG: solo alinea la barra con la división."},
        {"사이드 공조바를 끄고 기본 전체 하단바(1920px)로 돌아갑니다.", "Climate rail off. Back to the full-width bar.", "Barra de clima desactivada. Barra a todo el ancho."},
        {"전화 수신·발신을 분할 화면 전체 카드로 표시합니다.", "Calls fill the split screen.", "Las llamadas ocupan la pantalla dividida."},
        {"테마 전화 팝업을 끄고 HMG 분할위젯·순정 화면을 사용합니다.", "Theme call popup off. Using the HMG widget or stock screen.", "Aviso del tema desactivado. Se usa el widget HMG o la pantalla original."},
        {"전화 수신·발신을 위쪽 배너(받기·끊기)로 표시합니다.", "Calls appear in a top banner (answer/end).", "Las llamadas aparecen en un aviso superior."},
        {"음성명령 시작·인식 중 상단 가운데 팝업을 표시합니다.", "Shows a top popup while listening.", "Muestra un aviso superior al escuchar."},
        {"음성명령 상단 팝업을 껐습니다.", "Voice popup is off.", "Aviso de voz desactivado."},
        {"즐겨찾기 버튼: 짧게 ccNC 테마 · 길게 순정 5W 홈", "Star button: short = ccNC theme, long = stock 5W Home", "Botón estrella: corto = tema ccNC, largo = inicio original"},
        {"즐겨찾기 버튼 홈 전환을 껐습니다.", "Star button home toggle is off.", "Cambio con el botón estrella desactivado."},
        {"MEDIA 버튼: 짧게 ccNC 미디어 허브 · 길게 순정 5W 미디어", "MEDIA button: short = ccNC Media Hub, long = stock media", "Botón MEDIA: corto = ccNC, largo = multimedia original"},
        {"MEDIA 버튼 가로채기를 껐습니다.", "MEDIA button integration is off.", "Integración del botón MEDIA desactivada."},
        {"SETUP 버튼: 짧게 ccNC 설정 · 길게 순정 5W 설정", "SETUP button: short = ccNC settings, long = stock settings", "Botón SETUP: corto = ajustes ccNC, largo = originales"},
        {"SETUP 버튼 연동을 껐습니다.", "SETUP button integration is off.", "Integración del botón SETUP desactivada."},
        {"이 기기에서 홈 화면 설정을 열 수 없습니다.", "Can't open Home settings.", "No se pueden abrir los ajustes de inicio."},
        {"순정 공조 화면을 열 수 없습니다.", "Can't open the stock climate screen.", "No se puede abrir el clima original."},
        {"순정 하이브리드 앱을 열 수 없습니다.", "Can't open the stock hybrid app.", "No se puede abrir la app híbrida original."},
        {"도우미가 응답하지 않아 바꾸지 못했습니다.", "The helper did not respond, so nothing changed.", "El asistente no respondió; no se cambió nada."},
        {"로그 블랙박스를 켰습니다.", "Log Black Box is on.", "Caja negra de registros activada."},
        {"로그 블랙박스를 껐습니다. 버그를 되짚기 어려워집니다.", "Log Black Box is off. Bugs will be harder to trace.", "Caja negra desactivada. Será más difícil rastrear fallos."},
        {"주행 기록을 켰습니다. 차 안에만 저장됩니다.", "Drive log is on. It is stored only in the car.", "Registro de viaje activado. Solo se guarda en el coche."},
        {"주행 기록을 끄고 지웠습니다.", "Drive log is off and erased.", "Registro de viaje desactivado y borrado."},
        {"주행 기록을 USB에 저장하는 중…", "Saving the drive log to USB…", "Guardando el registro en el USB…"},
        {"주행 기록을 USB에 저장했습니다. 위치가 들어 있으니 공개된 곳에 올리지 마세요.", "Drive log saved to USB. It contains locations, so do not post it publicly.", "Registro guardado en el USB. Contiene ubicaciones: no lo publique."},
        {"아직 저장할 주행 기록이 없습니다.", "No drive log to save yet.", "Aún no hay registro que guardar."},
        {"USB를 찾지 못했습니다. USB를 꽂고 다시 눌러 주세요.", "USB not found. Insert a USB and try again.", "USB no encontrado. Conéctelo e inténtelo de nuevo."},
        {"주행 기록을 저장하지 못했습니다. USB를 확인하고 다시 눌러 주세요.", "Couldn't save the drive log. Check the USB and try again.", "No se pudo guardar. Revise el USB e inténtelo de nuevo."},
        {"아직 저장하고 있습니다. USB를 빼지 말고 기다려 주세요.", "Still saving. Please don't remove the USB.", "Aún se está guardando. No retire el USB."},
        {"진단 로그를 USB에 저장하고 있습니다. 최대 1분쯤 걸리니 USB를 빼지 마세요.", "Saving the diagnostic log to USB. It can take a minute; don't remove the USB.", "Guardando el registro en el USB. Puede tardar un minuto; no lo retire."},
        {"저장이 오래 걸리고 있습니다. USB를 빼지 말고 1분 뒤에 파일이 생겼는지 확인해 주세요.", "Saving is taking long. Keep the USB in and check for the file in a minute.", "Está tardando. Deje el USB y compruebe el archivo en un minuto."},
        {"도우미가 없어 로그를 저장하지 못했습니다. NEMESIS 묶음으로 설치해 주세요.", "No helper, so the log was not saved. Install with the NEMESIS package.", "Sin asistente no se guardó el registro. Instale el paquete NEMESIS."},
        {"순정 설정 앱을 열 수 없습니다.", "Can't open stock Settings.", "No se pueden abrir los ajustes originales."},
        {"하단바를 시작할 수 없습니다. 순정 하단줄을 사용합니다.", "Can't start the bottom bar. Using the stock bar.", "No se puede iniciar la barra. Se usa la original."},
        {"이 기기에서 순정 내비게이션을 열 수 없습니다.", "Can't open stock navigation.", "No se puede abrir la navegación original."},
        {"순정 내비가 경로 요청을 받지 않았습니다.", "Stock navigation did not accept the route.", "La navegación original no aceptó la ruta."},
        {"순정 내비 화면을 사용합니다.", "Using the stock navigation screen.", "Se usa la navegación original."},
        {"USB 기기가 연결되어 있지 않습니다.", "No USB device is connected.", "No hay ningún USB conectado."},
        {"이 기기에 선택할 수 있는 앱이 없습니다.", "No apps to choose from.", "No hay apps para elegir."},
        {"선택한 앱을 열 수 없습니다.", "Can't open the selected app.", "No se puede abrir la app elegida."},
        {"순정 하단줄에서 경로 상태를 확인하세요.", "Check the route on the stock bottom bar.", "Consulte la ruta en la barra original."},
        {"순정 분할 화면을 바꿀 수 없습니다.", "Can't change the stock split screen.", "No se puede cambiar la pantalla dividida original."},
        {"순정 미디어 화면을 열 수 없습니다.", "Can't open stock media.", "No se puede abrir la multimedia original."},
        {"미디어 화면을 열 수 없습니다.", "Can't open the media screen.", "No se puede abrir la pantalla multimedia."},
        {"좋아요를 저장하지 못했습니다.", "Couldn't save the favorite.", "No se pudo guardar el favorito."},
        {"경로 선택이 이미 끝났습니다.", "Route selection has already ended.", "La selección de ruta ya terminó."},
        {"순정 단추를 직접 눌러 주세요.", "Please press the stock button.", "Pulse el botón original."},
        {"지도를 다시 눌러 주세요.", "Please tap the map again.", "Toque el mapa de nuevo."},
        {"이 단추는 NEMESIS 도우미가 필요합니다.", "This button needs the NEMESIS helper.", "Este botón necesita el asistente NEMESIS."},
        {"순정 길안내 화면에서만 목록을 펼칠 수 있습니다.", "The list opens only during stock guidance.", "La lista solo se abre durante la guía original."},
        {"길안내 목록 버튼은 NEMESIS 도우미가 필요합니다.", "The guidance list button needs the NEMESIS helper.", "El botón de lista necesita el asistente NEMESIS."},
        {"지도 화면에서 다시 눌러 주세요.", "Try again on the map screen.", "Inténtelo de nuevo en el mapa."},
        {"순정 메뉴를 열지 못했습니다. 다시 눌러 주세요.", "Couldn't open the stock menu. Try again.", "No se pudo abrir el menú original. Inténtelo de nuevo."},
        {"이 기기에서 저장 위치를 선택할 수 없습니다.", "Can't choose a save location.", "No se puede elegir dónde guardar."},
        {"음성 메모를 내보냈습니다.", "Voice memo exported.", "Nota de voz exportada."},
        {"음성 메모를 내보낼 수 없습니다.", "Can't export the voice memo.", "No se puede exportar la nota de voz."},
        {"음성 메모를 저장할 수 없습니다.", "Can't save the voice memo.", "No se puede guardar la nota de voz."},
        {"저장할 녹음이 없습니다.", "Nothing recorded to save.", "No hay grabación que guardar."},
        {"음성 메모를 삭제할 수 없습니다.", "Can't delete the voice memo.", "No se puede eliminar la nota de voz."},
        {"오디오를 사용할 수 없습니다.", "Audio is unavailable.", "Audio no disponible."},
        {"음성 메모를 재생할 수 없습니다.", "Can't play the voice memo.", "No se puede reproducir la nota de voz."},
        {"순정 날씨 화면을 열 수 없습니다.", "Can't open stock Weather.", "No se puede abrir el tiempo original."},
        {"순정 미디어 제어를 사용할 수 없습니다.", "Stock media control is unavailable.", "Control multimedia original no disponible."},
        {"퀵 컨트롤 직접 제어가 꺼져 있습니다.", "Direct Quick Control is off.", "El control rápido directo está desactivado."},
        {"퀵 컨트롤 직접 제어가 꺼져 있어 대기 화면으로 이동합니다.", "Direct Quick Control is off. Opening Standby.", "Control directo desactivado. Se abre la pantalla de espera."},
        {"Wi-Fi 기능을 찾을 수 없어 설정으로 이동합니다.", "Wi-Fi not found. Opening settings.", "Wi-Fi no encontrado. Se abren los ajustes."},
        {"Wi-Fi 전환 권한이 없어 설정으로 이동합니다.", "No permission to switch Wi-Fi. Opening settings.", "Sin permiso para cambiar el Wi-Fi. Se abren los ajustes."},
        {"Wi-Fi 전환에 실패해 설정으로 이동합니다.", "Couldn't switch Wi-Fi. Opening settings.", "No se pudo cambiar el Wi-Fi. Se abren los ajustes."},
        {"내비 앱에서 음소거 중이라 순정 안내 음성 화면으로 이동합니다.", "Navigation is muted in its app. Opening stock guidance sound.", "La navegación está silenciada. Se abre el sonido de guía original."},
        {"집", "Home", "Casa"},
        {"회사", "Work", "Trabajo"},
        {"USB 가사: 새로 넣을 곡이 없어요", "USB lyrics: nothing new to add", "Letras USB: nada nuevo"},
    };

    /** 이름·파일이 끼는 문구. 더 자세한 모양이 먼저 온다. */
    private static final String[][] SHAPE = {
        {"^USB\\((.+)\\) 최상위에 (.+) 파일을 저장했습니다\\.$", "Saved $2 to the top folder of the USB ($1).", "Se guardó $2 en la carpeta principal del USB ($1)."},
        {"^USB가 없어 기기\\((.+)\\)에 저장했습니다\\.$", "No USB, so it was saved on the unit ($1).", "Sin USB: guardado en la unidad ($1)."},
        {"^USB 쓰기에 실패해 기기\\((.+)\\)에 저장했습니다\\.$", "USB write failed, so it was saved on the unit ($1).", "Falló el USB: guardado en la unidad ($1)."},
        {"^진단 로그 저장에 실패했습니다\\((.*)\\)\\. USB를 확인하고 다시 눌러 주세요\\.$", "Couldn't save the diagnostic log ($1). Check the USB and try again.", "No se pudo guardar el registro ($1). Revise el USB e inténtelo de nuevo."},
        {"^순정 설정에서 '(.+)' 항목을 선택하세요\\.$", "Choose '$1' in stock Settings.", "Elija '$1' en los ajustes originales."},
        {"^(.+) 화면을 열 수 없습니다\\.$", "Can't open $1.", "No se puede abrir $1."},
        {"^(.+) 길안내를 시작합니다\\.$", "Starting guidance to $1.", "Iniciando la guía a $1."},
        {"^순정 내비에서 길안내를 시작한 뒤 홈으로 돌아오면 (.+)\\(으\\)로 자동 저장됩니다\\.$", "Start guidance in stock navigation and return Home to save it as $1.", "Inicie la guía en la navegación original y vuelva al inicio para guardarla como $1."},
        {"^(.+)을\\(를\\) 순정 내비 등록 위치\\('(.+)'\\)\\(으\\)로 저장했습니다\\.$", "$1 saved as '$2' from stock navigation.", "$1 guardado como '$2' de la navegación original."},
        {"^(.+)을\\(를\\) 지금 위치로 저장했습니다\\.$", "$1 saved as the current location.", "$1 guardado con la ubicación actual."},
        {"^(.+)을\\(를\\) '(.+)'\\(으\\)로 저장했습니다\\.$", "$1 saved as '$2'.", "$1 guardado como '$2'."},
        {"^(.+)을\\(를\\) '(.+)'\\(으\\)로 등록했습니다\\. 이제 짧게 누르면 바로 길안내를 시작합니다\\.$", "$1 set to '$2'. A short tap now starts guidance.", "$1 asignado a '$2'. Una pulsación corta inicia la guía."},
        {"^(.+) 등록을 해제했습니다\\.$", "$1 cleared.", "$1 borrado."},
        {"^USB 가사 (\\d+)곡을 가져왔어요$", "USB lyrics: $1 songs added", "Letras USB: $1 canciones añadidas"},
    };

    private static Map<String, String[]> map;

    static String t(Context context, String ko) { return translate(ThemePrefs.language(context), ko); }

    static String translate(String lang, String ko) {
        int col = "en".equals(lang) ? 1 : "es".equals(lang) ? 2 : 0;
        if (col == 0 || ko == null || ko.isEmpty()) return ko;
        String[] row = table().get(ko);
        if (row != null) return row[col];
        for (String[] s : SHAPE) {
            Matcher m = Pattern.compile(s[0]).matcher(ko);
            if (!m.matches()) continue;
            String out = s[col];
            for (int i = 1; i <= m.groupCount(); i++) {
                String[] part = table().get(m.group(i));   // 집·회사 같은 이름은 안에서도 옮긴다
                out = out.replace("$" + i, part != null ? part[col] : m.group(i));
            }
            return out;
        }
        return ko;
    }

    private static synchronized Map<String, String[]> table() {
        if (map == null) {
            Map<String, String[]> m = new HashMap<String, String[]>(TEXT.length * 2);
            for (String[] r : TEXT) m.put(r[0], r);
            map = m;
        }
        return map;
    }
}
