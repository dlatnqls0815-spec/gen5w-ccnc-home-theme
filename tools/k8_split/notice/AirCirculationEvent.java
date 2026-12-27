// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

/** Known OEM air-circulation messages. Unknown events must remain on the stock UI. */
enum AirCirculationEvent {
    TUNNEL("터널에 진입하여 외부 공기를 차단합니다."),
    TUNNEL_WINDOWS("터널에 진입하여 외부 공기를 차단합니다. 창문이 닫힙니다."),
    AIR_BLOCK("쾌적한 실내 환경을 위해 외부 공기를 차단합니다."),
    AIR_BLOCK_WINDOWS("쾌적한 실내 환경을 위해 창문을 닫고 외부 공기를 차단합니다."),
    AIR_CLEAN_BLOCK("공기청정모드가 실행되어 외부 공기를 차단합니다."),
    WASHER("와셔액 냄새 유입을 줄이기 위해 내부 공기 순환 모드로 전환합니다."),
    SMART_VENT("지능형 공기 순환이 시작됩니다."),
    AUTO_DEFOG_CLEAR("오토 디포그 기능 작동으로 외부 공기 차단을 해제합니다.");

    final String message;
    AirCirculationEvent(String message){this.message=message;}

    static AirCirculationEvent parse(String value){
        if(value==null)return null;
        try{return valueOf(value);}catch(IllegalArgumentException ignored){return null;}
    }

    /** K8 1.0.81: matches known OEM external-air / tunnel / washer / smart-vent banner messages (ko/en). */
    static boolean isAirNoticeText(String text){
        if(text==null)return false;
        String s=text.trim();
        if(s.isEmpty() || s.length()>StockNoticeKind.MAX_TEXT)return false;
        for(AirCirculationEvent e:values())if(e.message.equals(s))return true;
        if(s.contains("외부 공기를 차단")
            || s.contains("외부 공기 차단")
            || s.contains("외부공기 차단")
            || s.contains("외부 공기가 차단")
            || s.contains("내부 공기 순환")
            || s.contains("내기 순환")
            || s.contains("내기순환")
            || s.contains("지능형 공기 순환"))return true;
        String low=s.toLowerCase(java.util.Locale.ROOT);
        if(low.contains("outside air") && (low.contains("block") || low.contains("shut")
                || low.contains("recircul") || low.contains("cancel") || low.contains("off") || low.contains("stop")))
            return true;
        return low.contains("recirculation mode") || low.contains("smart ventilation");
    }
}
