package org.wolfnative.library;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Shows the supplied Wolfrium wordmark while the library opens. */
public final class SplashActivity extends Activity {
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(org.wolfnative.sample.AppLanguage.wrap(base));
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable openLibrary = () -> {
        if (isFinishing() || isDestroyed()) return;
        Intent library = new Intent(this, LibraryActivity.class);
        if (getIntent().getExtras() != null) library.putExtras(getIntent().getExtras()); // debug hooks, see LibraryActivity
        startActivity(library);
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Own light/dark themes: the phone's forced dark mode (Honor HwForceDarkManager) must not repaint our views;
        // it blanked Wolfrium's fox in the library while scrolling.
        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(
                android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR |
                android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        ImageView wordmark = new ImageView(this);
        wordmark.setImageResource(R.drawable.wolficontext);
        wordmark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int width = Math.round(300 * getResources().getDisplayMetrics().density);
        int height = Math.round(width * 180f / 631f);
        root.addView(wordmark, new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
        setContentView(root);
        handler.postDelayed(openLibrary, 700);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(openLibrary);
        super.onDestroy();
    }
}
