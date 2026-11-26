package rikka.rish;

import android.annotation.SuppressLint;
import android.os.IBinder;
import android.util.Log;

public class RishConfig {

    private static final String TAG = "RISHConfig";

    static final int TRANSACTION_createHost = 0;
    static final int TRANSACTION_setWindowSize = 1;
    static final int TRANSACTION_getExitCode = 2;

    private static IBinder binder;
    private static String interfaceToken;
    private static int transactionCodeStart;
    private static String libraryPath;

    static IBinder getBinder() {
        return binder;
    }

    static String getInterfaceToken() {
        return interfaceToken;
    }

    static int getTransactionCode(int code) {
        return transactionCodeStart + code;
    }

    public static void setLibraryPath(String path) {
        libraryPath = path;
    }

    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private static void loadLibrary() {
        // Sovereign deviation (Stage 3, 2026-11-25): upstream loads librish.so
        // uncaught. Sovereign ships librish.so for arm64-v8a (built from the
        // Shizuku-API rish sources with NDK r27c), so the load succeeds on
        // target devices; the try/catch stays as a safety net so an install
        // without the native library (other ABIs) degrades to AIDL-only
        // instead of killing the server process.
        try {
            if (libraryPath == null) {
                System.loadLibrary("rish");
            } else {
                System.load(libraryPath + "/librish.so");
            }
        } catch (Throwable tr) {
            Log.w(TAG, "librish not loaded (rish shell unavailable): " + tr.getMessage());
        }
    }

    public static void init(String interfaceToken, int transactionCodeStart) {
        Log.d(TAG, "init (server) " + interfaceToken + " " + transactionCodeStart);
        RishConfig.interfaceToken = interfaceToken;
        RishConfig.transactionCodeStart = transactionCodeStart;
        loadLibrary();
    }

    public static void init(IBinder binder, String interfaceToken, int transactionCodeStart) {
        Log.d(TAG, "init (client) " + binder + " " + interfaceToken + " " + transactionCodeStart);
        RishConfig.binder = binder;
        RishConfig.interfaceToken = interfaceToken;
        RishConfig.transactionCodeStart = transactionCodeStart;
        loadLibrary();
    }
}
