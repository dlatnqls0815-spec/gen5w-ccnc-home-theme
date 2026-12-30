"""PC only. Run with --split PATH_TO_blackr-split and optionally --log FILE."""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile

from k8_split import overlay


def check_entry(work):
    code = overlay.entry(work).read_text(encoding="utf8")
    poll = code.split("Runnable poll =", 1)[1].split("Runnable scan =", 1)[0]
    worker, ui = poll.split("ui.post(", 1)
    assert 'new HandlerThread("custom-split-config")' in code
    assert "new Handler(workerThread.getLooper()); worker.post(poll);" in code
    assert "ui.post(poll)" not in code and "poll.run()" not in code
    assert 'call(CONFIG, "snapshot"' in worker and 'call(CONFIG,' not in ui
    assert 'pages().contains("k8_open")' in worker
    assert 'restore.begin(isNewBoot,pages().getBoolean("k8_open",false))' in ui
    assert 'if (result == null) { active = false; keys.clear(); }' in ui
    assert 'active = result.getBoolean("active", false)' in ui
    retry = ui.rsplit("}});", 1)[1].split("}};", 1)[0].strip()
    assert retry == 'if (worker != null) worker.postDelayed(this, 1000);'
    assert 'lastConfig > (cover.attached()?15000L:3500L)' in code
    assert 'gate("loaded")' in code and 'boot scan start=' in code

    # Execute the emitted Java condition with a counting Settings stand-in.
    # All combinations must give the same climate decision as an unconditional read.
    read = re.search(r'int splitState=[^;]+;', ui).group()
    lookup = worker[worker.index("Bundle snapshot = null;"):worker.index("final long answered=")]
    source = """
class BootRead {
    static int reads, state;
    static boolean blocked;
    static BootRead restore=new BootRead(), context=restore;
    static class Bundle {}
    static Object CONFIG=new Object();
    BootRead worker=this;
    int attempts, retries;
    Bundle result;
    Bundle call(Object uri,String method,Object arg,Object extras){
        if(++attempts==1)throw new IllegalArgumentException();
        return attempts==2?null:new Bundle();
    }
    void postDelayed(BootRead task,int ms){
        assert task==this && ms==1000;
        retries++;
    }
    void poll(){
        """ + lookup + """
        result=snapshot;
        """ + retry + """
    }
    boolean blocked(){return blocked;}
    BootRead getContentResolver(){return this;}
    static class Settings {
        static class System {
            static int getInt(Object resolver,String key,int fallback){
                reads++;
                return state;
            }
        }
    }
    public static void main(String[] args){
        for(int i=1;i<=3;i++){
            context.poll();
            assert context.retries==i && (context.result!=null)==(i==3);
        }
        for(int mask=0;mask<16;mask++)for(state=-1;state<=2;state++){
            blocked=(mask&1)!=0;
            boolean wanted=(mask&2)!=0, climateHostReady=(mask&4)!=0;
            long climateSession=mask&8;
            reads=0;
            """ + read + """
            assert reads==(mask==14?1:0);
            assert splitState==(mask==14?state:-1);
        }
    }
}
"""
    path = work / "BootRead.java"
    path.write_text(source, encoding="utf8")
    subprocess.run(["javac", "-d", work, path], check=True)
    subprocess.run(["java", "-ea", "-cp", work, "BootRead"], check=True)


def frames(log):
    # Skipped frames measure lateness, not the exact time a callback blocked.
    for boot in log.read_text(encoding="utf-8-sig").split("### boot ")[1:]:
        pid = re.search(r"splitscreen pid=(\d+)", boot)[1]
        events = re.findall(r"([+-][\d.]+) I/Choreographer\(" + pid + r"\): Skipped (\d+)", boot)
        print(boot.split()[0], *(f"{float(t)-int(n)/60:.2f}..{t} ({n})" for t, n in events))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", type=Path, default=overlay.SPLIT)
    parser.add_argument("--log", type=Path)
    args = parser.parse_args()
    overlay.HOOK = args.split / "hook/src/kr/blackr/split/hook"
    with tempfile.TemporaryDirectory(dir=overlay.HERE) as folder:
        check_entry(Path(folder))
    print("SPLIT_BOOT_OK")
    if args.log:
        frames(args.log)
