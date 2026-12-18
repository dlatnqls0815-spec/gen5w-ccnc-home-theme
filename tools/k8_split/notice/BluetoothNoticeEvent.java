// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

/** Accept only the exact connection events supported by the verified IPC sender. */
final class BluetoothNoticeEvent {
    final BluetoothNoticeMessage.Kind kind; final boolean connected;
    private BluetoothNoticeEvent(BluetoothNoticeMessage.Kind kind,boolean connected){this.kind=kind;this.connected=connected;}
    static BluetoothNoticeEvent parse(String name){
        if(name==null)return null;
        switch(name){
            case "A2DP_CONNECTED": case "AUDIO_CONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.AUDIO,true);
            case "A2DP_DISCONNECTED": case "AUDIO_DISCONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.AUDIO,false);
            case "HFP_CONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.HANDS_FREE,true);
            case "HFP_DISCONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.HANDS_FREE,false);
            case "COMBINED_CONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.COMBINED,true);
            case "COMBINED_DISCONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.COMBINED,false);
            case "DEVICE_CONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.DEVICE,true);
            case "DEVICE_DISCONNECTED": return new BluetoothNoticeEvent(BluetoothNoticeMessage.Kind.DEVICE,false);
            default:return null;
        }
    }
}
