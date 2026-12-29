"""PC 블루투스를 차 블루투스처럼 써서 휴대폰을 에뮬레이터의 차 앱에 상시 연결한다.

  휴대폰 앱 --(블루투스 RFCOMM, 실차와 같은 서비스 UUID)--> PC --(adb forward)--> 에뮬레이터의 차 앱

개선점:
- Windows Named Mutex로 단일 인스턴스 보장 (중복 실행 방지)
- k8home 내장 브리지 우선 타깃(기본 --target auto): 구 별도 앱(io.github.k8mediabridge) 포트 충돌 자동 방지
- 에뮬레이터가 꺼져 있거나 재시작돼도 종료되지 않고 RFCOMM 서버 유지 + 5초마다 adb forward 자동 복구
- pythonw.exe 백그라운드 무창 실행 지원 + %TEMP%/bt_car_bridge_status.json 실시간 상태 기록
"""
import argparse
import ctypes
import json
import os
import socket
import subprocess
import sys
import threading
import time
import uuid
from ctypes import wintypes as w

SERVICE = uuid.UUID("c7a49f20-6e31-4b5a-9c82-18f40d2a7e51")  # BridgeProtocol.SERVICE_UUID
CAR_PORT, PC_PORT = 47821, 47831
SDK = os.environ.get("ANDROID_HOME") or os.path.expanduser(r"~\.local\share\android-sdk")
ADB = os.path.join(SDK, "platform-tools", "adb.exe")
TEMP_DIR = os.environ.get("TEMP", ".")
LOG = os.path.join(TEMP_DIR, "bt_car_bridge.log")
STATUS_FILE = os.path.join(TEMP_DIR, "bt_car_bridge_status.json")
PID_FILE = os.path.join(TEMP_DIR, "bt_car_bridge.pid")
MUTEX_NAME = "Local\\K8CcncBtCarBridgeMutex_v1"

ANY = "00:00:00:00:00:00"
NS_BTH, BTHPROTO_RFCOMM, SOL_RFCOMM = 16, 3, 3
SO_BTH_AUTHENTICATE, SO_BTH_ENCRYPT = -0x7FFFFFFF, 2
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)

_state_lock = threading.Lock()
_current_status = {
    "pid": os.getpid(),
    "state": "starting",
    "target": "auto",
    "serial": "emulator-5580",
    "detail": "초기화 중",
    "updated_at": 0.0,
}
_phone_connected = False
_mutex_handle = None


class SockaddrBth(ctypes.Structure):
    _pack_ = 1
    _fields_ = [
        ("family", ctypes.c_ushort),
        ("addr", ctypes.c_ulonglong),
        ("service", ctypes.c_byte * 16),
        ("port", ctypes.c_ulong),
    ]


class SocketAddress(ctypes.Structure):
    _fields_ = [("sockaddr", ctypes.c_void_p), ("length", ctypes.c_int)]


class CsAddr(ctypes.Structure):
    _fields_ = [
        ("local", SocketAddress),
        ("remote", SocketAddress),
        ("type", ctypes.c_int),
        ("protocol", ctypes.c_int),
    ]


class QuerySet(ctypes.Structure):
    _fields_ = [
        ("size", w.DWORD),
        ("name", w.LPWSTR),
        ("classId", ctypes.c_void_p),
        ("version", w.LPWSTR),
        ("comment", w.LPWSTR),
        ("nameSpace", w.DWORD),
        ("provider", ctypes.c_void_p),
        ("context", w.LPWSTR),
        ("protocols", w.DWORD),
        ("protocolList", ctypes.c_void_p),
        ("query", w.LPWSTR),
        ("addrCount", w.DWORD),
        ("addrs", ctypes.POINTER(CsAddr)),
        ("flags", w.DWORD),
        ("blob", ctypes.c_void_p),
    ]


def acquire_single_instance():
    global _mutex_handle
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel32.CreateMutexW.argtypes = [ctypes.c_void_p, w.BOOL, w.LPCWSTR]
    kernel32.CreateMutexW.restype = w.HANDLE
    handle = kernel32.CreateMutexW(None, False, MUTEX_NAME)
    err = ctypes.get_last_error()
    if not handle:
        return True
    if err == 183:  # ERROR_ALREADY_EXISTS
        kernel32.CloseHandle(handle)
        return False
    _mutex_handle = handle
    try:
        with open(PID_FILE, "w", encoding="utf-8") as f:
            f.write(str(os.getpid()))
    except OSError:
        pass
    return True


def write_status(state=None, detail=None, target=None, serial=None):
    with _state_lock:
        if state is not None:
            _current_status["state"] = state
        if detail is not None:
            _current_status["detail"] = detail
        if target is not None:
            _current_status["target"] = target
        if serial is not None:
            _current_status["serial"] = serial
        _current_status["pid"] = os.getpid()
        _current_status["updated_at"] = round(time.time(), 1)
        payload = json.dumps(_current_status, ensure_ascii=False)
    tmp = STATUS_FILE + ".tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as f:
            f.write(payload)
        os.replace(tmp, STATUS_FILE)
    except OSError:
        pass


def say(text):
    line = time.strftime("%H:%M:%S ") + text
    if sys.stdout is not None:
        try:
            print(line, flush=True)
        except OSError:
            pass
    try:
        with open(LOG, "a", encoding="utf-8") as log:
            log.write(line + "\n")
    except OSError:
        pass


def advertise(server):
    """Publishes the RFCOMM service UUID so the phone discovers this PC as the car."""
    guid = (ctypes.c_byte * 16).from_buffer_copy(SERVICE.bytes_le)
    address = SockaddrBth(family=socket.AF_BLUETOOTH, port=server.getsockname()[1])
    here = SocketAddress(ctypes.addressof(address), ctypes.sizeof(address))
    info = CsAddr(local=here, remote=here, type=socket.SOCK_STREAM, protocol=BTHPROTO_RFCOMM)
    query = QuerySet(
        size=ctypes.sizeof(QuerySet),
        name="K8 Media Bridge (PC)",
        classId=ctypes.addressof(guid),
        nameSpace=NS_BTH,
        addrCount=1,
        addrs=ctypes.pointer(info),
    )
    winsock = ctypes.WinDLL("ws2_32", use_last_error=True)
    if winsock.WSASetServiceW(ctypes.byref(query), 0, 0):
        raise OSError(f"블루투스 서비스 등록 실패 (WSA {winsock.WSAGetLastError()})")


def adb(args, *command, timeout=12):
    return subprocess.run(
        [ADB, "-P", str(args.adb_port), "-s", args.serial, *command],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        creationflags=NO_WINDOW,
    )


def resolve_target(args):
    if args.target in ("k8home", "standalone"):
        return args.target
    r = adb(args, "shell", "pm path io.github.k8home", timeout=8)
    if r.returncode == 0 and "package:" in (r.stdout or ""):
        return "k8home"
    return "standalone"


def prepare_car(args, wake_app=True):
    """Ensures adb forward and the target car bridge service are ready without port conflicts."""
    done = adb(args, "forward", f"tcp:{PC_PORT}", f"tcp:{CAR_PORT}", timeout=10)
    if done.returncode:
        raise OSError(f"에뮬레이터({args.serial}) 미연결: {(done.stderr or '').strip()}")

    target = resolve_target(args)
    if not wake_app:
        return target

    ps_out = (adb(args, "shell", "ps", timeout=8).stdout or "")
    if target == "k8home":
        # Prevent old standalone app from holding 47821 when using embedded k8home bridge.
        if "io.github.k8mediabridge" in ps_out:
            adb(args, "shell", "am force-stop io.github.k8mediabridge", timeout=8)
            time.sleep(0.5)
        tcp_out = (adb(args, "shell", "cat /proc/net/tcp6 /proc/net/tcp", timeout=8).stdout or "").upper()
        if ":BACD " not in tcp_out:
            adb(args, "shell", "am startservice -n io.github.k8home/.bridge.net.CarBridgeService", timeout=8)
            if "io.github.k8home" not in ps_out:
                adb(args, "shell", "am start -n io.github.k8home/com.android.launcher3.view.Launcher", timeout=8)
            time.sleep(2.5)
    else:
        if "io.github.k8home" in ps_out:
            adb(args, "shell", "am force-stop io.github.k8home", timeout=8)
            time.sleep(0.5)
        if "io.github.k8mediabridge" not in ps_out:
            adb(args, "shell", "am start -n io.github.k8mediabridge/.ui.CarMediaActivity", timeout=8)
            time.sleep(3.5)
    return target


def watchdog_loop(args):
    """Keeps adb forward and live status JSON fresh even across emulator restarts."""
    while True:
        time.sleep(5)
        if _phone_connected:
            write_status(state="connected")
            continue
        try:
            target = prepare_car(args, wake_app=False)
            write_status(state="waiting", target=target, detail=f"휴대폰 연결 대기 ({target})")
        except (OSError, subprocess.TimeoutExpired):
            write_status(state="emu_off", detail=f"에뮬레이터({args.serial}) 꺼짐 · 자동 대기")


def pump(name, source, target, ends):
    count, why = 0, "닫음"
    try:
        while True:
            data = source.recv(16384)
            if not data:
                break
            target.sendall(data)
            count += len(data)
    except OSError as e:
        why = f"오류 {e}"
    ends.append(f"{name} {why} (받은 양 {count}바이트)")
    for s in (source, target):
        try:
            s.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass


def relay(phone, car):
    ends = []
    back = threading.Thread(target=pump, args=("차 앱", car, phone, ends), daemon=True)
    back.start()
    pump("휴대폰", phone, car, ends)
    back.join(3)
    return ends


def main():
    global _phone_connected
    if sys.stdout is not None:
        try:
            sys.stdout.reconfigure(encoding="utf-8")
        except Exception:
            pass

    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial", default="emulator-5580")
    parser.add_argument("--adb-port", type=int, default=5037)
    parser.add_argument("--target", choices=("auto", "k8home", "standalone"), default="auto")
    args = parser.parse_args()

    if not acquire_single_instance():
        return

    write_status(state="starting", target=args.target, serial=args.serial, detail="블루투스 서버 시작 중")

    server = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
    for option in (SO_BTH_AUTHENTICATE, SO_BTH_ENCRYPT):
        server.setsockopt(SOL_RFCOMM, option, 1)
    server.bind((ANY, -1))
    server.listen(1)
    server.settimeout(1)
    advertise(server)

    # Never exit if emulator is currently off; prepare when available and let watchdog keep retrying.
    try:
        target = prepare_car(args, wake_app=True)
        write_status(state="waiting", target=target, detail=f"휴대폰 연결 대기 ({target})")
        say(f"준비됨({target}). 휴대폰 앱에서 차량으로 이 PC({socket.gethostname()})를 고르면 연결됩니다.")
    except (OSError, subprocess.TimeoutExpired) as e:
        write_status(state="emu_off", detail=f"에뮬레이터({args.serial}) 꺼짐 · 자동 대기")
        say(f"에뮬레이터 대기 모드로 시작함: {e}")

    threading.Thread(target=watchdog_loop, args=(args,), daemon=True).start()

    while True:
        try:
            phone, _ = server.accept()
        except TimeoutError:
            continue
        except OSError as e:
            say(f"RFCOMM accept 오류: {e}")
            time.sleep(2)
            continue

        with phone:
            phone.settimeout(None)
            say("휴대폰 연결됨")
            try:
                target = prepare_car(args, wake_app=True)
                with socket.create_connection(("127.0.0.1", PC_PORT), 5) as car:
                    car.settimeout(None)
                    _phone_connected = True
                    write_status(state="connected", target=target, detail=f"휴대폰 ↔ {target} 연결됨")
                    for end in relay(phone, car):
                        say("  " + end)
            except (OSError, subprocess.TimeoutExpired) as e:
                say(f"차 앱에 잇지 못함: {e}")
                write_status(state="emu_off", detail=f"차 앱 연결 실패: {e}")
            finally:
                _phone_connected = False
        try:
            target = prepare_car(args, wake_app=False)
            write_status(state="waiting", target=target, detail=f"휴대폰 연결 대기 ({target})")
        except (OSError, subprocess.TimeoutExpired):
            write_status(state="emu_off", detail=f"에뮬레이터({args.serial}) 꺼짐 · 자동 대기")
        say("연결 끊김, 다시 기다리는 중")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except OSError as e:
        write_status(state="error", detail=f"시작 실패: {e}")
        say(f"시작 실패: {e}")
        sys.exit(1)
