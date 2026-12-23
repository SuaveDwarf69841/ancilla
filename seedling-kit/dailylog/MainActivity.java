package app.dailylog.tracker;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Seedling: lets Leaf, your private on-phone guide, read a summary and show its mascot here.
        getBridge().getWebView().addJavascriptInterface(new SeedlingNative(this), "SeedlingNative");
    }
}
