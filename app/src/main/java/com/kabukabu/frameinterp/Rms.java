package com.kabukabu.frameinterp;

import android.os.IBinder;
import android.os.Parcel;

/**
 * vivo "rms" binder vote, adapted from AndroPlus-org/vivo-HighRefresh-NoRoot
 * (MIT License). Raw Parcels, no interface token; caller 0 = system_server.
 * Handle range differs from vivo HiHz (900001) to avoid collisions.
 */
final class Rms {
    private static final int TX_RELEASE = 24, TX_GET = 26, TX_ACQUIRE_V2 = 31;
    static final long HANDLE = 900101;
    private static final int FLAGS = 14;
    private static final int PRIORITY = -50; // below vivo HiHz (-1) so both can coexist
    private static long current = HANDLE;
    private static int votedFps = 0;

    private Rms() {}

    static IBinder binder() {
        try {
            return (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class)
                    .invoke(null, "rms");
        } catch (Throwable t) {
            return null;
        }
    }

    static synchronized boolean vote(int fps) {
        // fiOn() rewrites settings every 500ms; re-voting each time toggles
        // the handle and can reset MEMC, so only vote on change.
        if (fps == votedFps) return true;
        IBinder b = binder();
        if (b == null) return false;
        long old = current;
        long handle = old == HANDLE ? HANDLE + 1 : HANDLE;
        Parcel d = Parcel.obtain();
        try {
            d.writeLong(handle);
            d.writeString("FixRate");
            d.writeString("FrameInterp");
            d.writeInt(-1);
            d.writeInt(0);
            d.writeInt(fps);
            d.writeInt(0);
            d.writeInt(0);
            d.writeInt(0);
            d.writeInt(PRIORITY);
            d.writeInt(0);
            d.writeInt(0);
            d.writeInt(0);
            d.writeInt(FLAGS);
            d.writeInt(0);
            d.writeInt(0);
            if (!b.transact(TX_ACQUIRE_V2, d, null, IBinder.FLAG_ONEWAY)) return false;
        } catch (Throwable t) {
            return false;
        } finally {
            d.recycle();
        }
        current = handle;
        votedFps = fps;
        release(b, old);
        return true;
    }

    static synchronized boolean release() {
        if (votedFps == 0) return true; // nothing voted: no binder call
        votedFps = 0;
        IBinder b = binder();
        if (b == null) return false;
        return release(b, HANDLE) & release(b, HANDLE + 1);
    }

    /** Release both handles even if this process never voted. The vote
     *  survives the death of the voting process, so after a Shizuku/FiService
     *  restart votedFps==0 here but the old vote may still be fixed. */
    static synchronized boolean forceRelease() {
        votedFps = 0;
        IBinder b = binder();
        if (b == null) return false;
        return release(b, HANDLE) & release(b, HANDLE + 1);
    }

    private static boolean release(IBinder b, long handle) {
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(0);
            d.writeLong(handle);
            return b.transact(TX_RELEASE, d, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable t) {
            return false;
        } finally {
            d.recycle();
        }
    }

    static float rate() {
        IBinder b = binder();
        if (b == null) return 0;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            b.transact(TX_GET, d, r, 0);
            r.readException();
            return r.readFloat();
        } catch (Throwable t) {
            return 0;
        } finally {
            d.recycle();
            r.recycle();
        }
    }
}
