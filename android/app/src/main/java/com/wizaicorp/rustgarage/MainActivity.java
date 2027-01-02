package com.wizaicorp.rustgarage;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** İnternet varsa oyun sayfasının güncelini indirir; yoksa son indirileni, o da yoksa APK içindekini açar. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.local";
    private static final String GUNCEL = "https://raw.githubusercontent.com/hakanerbasss/rust-garage/main/index.html";
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(0xff0b0d12);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!HOST.equals(r.getUrl().getHost())) return empty();
                String path = r.getUrl().getPath();
                if (path == null || path.length() < 2) path = "/index.html";
                String type = path.endsWith(".png") ? "image/png" : path.endsWith(".js") ? "text/javascript" : path.endsWith(".html") ? "text/html" : "text/plain";
                try {
                    if ("/index.html".equals(path)) return new WebResourceResponse(type, "utf-8", sayfa());
                    return new WebResourceResponse(type, "utf-8", getAssets().open(path.substring(1)));
                } catch (IOException e) {
                    return empty();
                }
            }

            // API 24+ çağırır (derleme jar'ı API 23)
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost());
            }
        });
        // sayfadaki "Oyundan ayrıl" düğmesi
        web.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void kapat() {
                runOnUiThread(new Runnable() { public void run() { finishAndRemoveTask(); } });
            }

            @android.webkit.JavascriptInterface
            public void hazir() {
                saglamYap();
            }
        }, "Uygulama");
        setContentView(web);
        web.requestFocus();
        web.loadUrl("https://" + HOST + "/index.html");
    }

    // Güncelleme düzeni:
    //   index.html  = son indirilen sürüm (henüz sınanmamış olabilir)
    //   saglam.html = en son sorunsuz açılan sürüm
    //   APK içindeki = her zaman çalışan yedek
    // İndirilen sürüm iki açılışta "hazır" demezse kötü sayılır ve bir daha açılmaz.
    // Sayfanın adresi aynı kalır, böylece kayıtlı ilerleme silinmez.
    private volatile String acilan = "";   // bu açılışta gösterilen indirilmiş sürümün özeti ("" = paketteki)

    private SharedPreferences ayar() { return getSharedPreferences("guncelleme", MODE_PRIVATE); }

    private InputStream sayfa() throws IOException {
        File son = new File(getFilesDir(), "index.html"), saglam = new File(getFilesDir(), "saglam.html");
        SharedPreferences a = ayar();
        // Play'den ya da elle yeni APK kurulduysa eski indirmeler paketten geride olabilir: sil
        int surum = surumKodu();
        if (a.getInt("apk", 0) != surum) {
            son.delete();
            saglam.delete();
            a.edit().clear().putInt("apk", surum).commit();
        }
        indir(son);
        byte[] veri = oku(son);
        if (veri != null) {
            String oz = ozet(veri);
            if (!oz.equals(a.getString("kotu", ""))) {
                if (oz.equals(a.getString("saglam", ""))) { acilan = oz; return new ByteArrayInputStream(veri); }
                int deneme = oz.equals(a.getString("deneme", "")) ? a.getInt("sayi", 0) : 0;
                if (deneme < 2) {
                    a.edit().putString("deneme", oz).putInt("sayi", deneme + 1).commit();
                    acilan = oz;
                    return new ByteArrayInputStream(veri);
                }
                a.edit().putString("kotu", oz).commit();
            }
        }
        byte[] eski = oku(saglam);
        acilan = "";
        return eski != null ? new ByteArrayInputStream(eski) : getAssets().open("index.html");
    }

    // sayfa "hazırım" deyince gösterilen indirilmiş sürüm sağlam sayılır
    private void saglamYap() {
        String oz = acilan;
        byte[] veri = oku(new File(getFilesDir(), "index.html"));
        if (oz.length() == 0 || veri == null || !oz.equals(ozet(veri))) return;
        if (yaz(new File(getFilesDir(), "saglam.html"), veri))
            ayar().edit().putString("saglam", oz).remove("deneme").remove("sayi").commit();
    }

    // yalnız kendi HTTPS adresimizden; yarım ya da bozuk indirme eldeki dosyaya dokunmaz
    private void indir(File son) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(GUNCEL).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(4000);
            c.setReadTimeout(6000);
            if (c.getResponseCode() != 200) return;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) {
                o.write(buf, 0, n);
                if (o.size() > 20000000) return;
            }
            in.close();
            byte[] veri = o.toByteArray();
            String metin = new String(veri, "UTF-8").trim();
            if (metin.contains("RUST GARAGE") && metin.endsWith("</html>")) yaz(son, veri);
        } catch (IOException e) {
            // internet yok: eldeki sürüm açılır
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private boolean yaz(File hedef, byte[] veri) {
        File gecici = new File(getFilesDir(), hedef.getName() + ".tmp");
        try {
            FileOutputStream f = new FileOutputStream(gecici);
            try { f.write(veri); f.getFD().sync(); } finally { f.close(); }
            return gecici.renameTo(hedef);
        } catch (IOException e) {
            return false;
        }
    }

    private static byte[] oku(File f) {
        if (!f.isFile()) return null;
        try {
            InputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                return o.toByteArray();
            } finally { in.close(); }
        } catch (IOException e) {
            return null;
        }
    }

    private static String ozet(byte[] veri) {
        try {
            return new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(veri)).toString(16);
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(veri.length);
        }
    }

    private int surumKodu() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private static WebResourceResponse empty() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    // Oyun kolu: tuş ve çubukları doğrudan sayfaya iletir (WebView bazı cihazlarda iletmiyor).
    private final float[] tus = new float[17];
    private final float[] eksen = new float[4];
    private final int[] kodlar = {96, 97, 99, 100, 102, 103, 104, 105, 109, 108, 106, 107, 19, 20, 21, 22, 110};

    private boolean koldan(int kaynak) {
        return (kaynak & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (kaynak & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private void ilet() {
        StringBuilder s = new StringBuilder("window.__kol&&window.__kol([");
        for (float v : tus) s.append(v).append(',');
        s.setLength(s.length() - 1);
        s.append("],[").append(eksen[0]).append(',').append(eksen[1]).append(',').append(eksen[2]).append(',').append(eksen[3]).append("])");
        web.evaluateJavascript(s.toString(), null);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (koldan(e.getSource())) {
            for (int i = 0; i < kodlar.length; i++)
                if (kodlar[i] == e.getKeyCode()) {
                    tus[i] = e.getAction() == KeyEvent.ACTION_DOWN ? 1 : 0;
                    ilet();
                    return true;
                }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK && e.getAction() == MotionEvent.ACTION_MOVE) {
            eksen[0] = e.getAxisValue(MotionEvent.AXIS_X);
            eksen[1] = e.getAxisValue(MotionEvent.AXIS_Y);
            eksen[2] = e.getAxisValue(MotionEvent.AXIS_Z);
            eksen[3] = e.getAxisValue(MotionEvent.AXIS_RZ);
            tus[6] = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            tus[7] = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X), hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            tus[14] = hx < -0.5f ? 1 : 0;
            tus[15] = hx > 0.5f ? 1 : 0;
            tus[12] = hy < -0.5f ? 1 : 0;
            tus[13] = hy > 0.5f ? 1 : 0;
            ilet();
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onPause() { web.onPause(); web.pauseTimers(); super.onPause(); }

    @Override
    protected void onResume() { super.onResume(); web.resumeTimers(); web.onResume(); }

    @Override
    public void onBackPressed() { moveTaskToBack(true); }
}
