// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

/** Known OEM air-circulation messages. Unknown events must remain on the stock UI. */
enum AirCirculationEvent {
    TUNNEL("터널에 진입하여 외부 공기를 차단합니다."),
    TUNNEL_WINDOWS("터널에 진입하여 외부 공기를 차단합니다. 창문이 닫힙니다."),
    AIR_BLOCK("쾌적한 실내 환경을 위해 외부 공기를 차단합니다."),
    AIR_BLOCK_WINDOWS("쾌적한 실내 환경을 위해 창문을 닫고 외부 공기를 차단합니다."),
    WASHER("와셔액 냄새 유입을 줄이기 위해 내부 공기 순환 모드로 전환합니다."),
    SMART_VENT("지능형 공기 순환이 시작됩니다.");

    final String message;
    AirCirculationEvent(String message){this.message=message;}

    static AirCirculationEvent parse(String value){
        if(value==null)return null;
        try{return valueOf(value);}catch(IllegalArgumentException ignored){return null;}
    }
}
