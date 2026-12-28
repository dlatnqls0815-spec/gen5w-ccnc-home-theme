package navlab;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

public final class SplitStandIn extends Service {
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int f, int id) { kr.blackr.split.hook.NavLab.start(this, i == null ? 0 : i.getIntExtra("busy", 0), i == null ? 0 : i.getIntExtra("block", 0), i != null && i.getBooleanExtra("defer", false)); return START_STICKY; }
}
