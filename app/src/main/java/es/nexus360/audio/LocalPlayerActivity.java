package es.nexus360.audio;

import android.app.Activity;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.*;
import android.widget.LinearLayout;
import android.widget.Button;
import android.widget.Toast;

public class LocalPlayerActivity extends Activity {
    private static final int PICK_AUDIO=820;
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff10111a);
        root.setFitsSystemWindows(true);
        Button back=new Button(this);
        back.setText("Volver a NEXUS 360");
        back.setAllCaps(false);
        back.setOnClickListener(v -> finish());
        root.addView(back,new LinearLayout.LayoutParams(-1,-2));
        web=new WebView(this);
        web.setBackgroundColor(Color.rgb(16,17,26));
        root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setBlockNetworkLoads(true);
        settings.setMediaPlaybackRequiresUserGesture(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r){ return true; }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params){
                if(chooser!=null)chooser.onReceiveValue(null);
                chooser=callback;
                Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("audio/*");
                try{startActivityForResult(i,PICK_AUDIO);}
                catch(ActivityNotFoundException e){chooser.onReceiveValue(null);chooser=null;Toast.makeText(LocalPlayerActivity.this,"No hay selector de archivos",Toast.LENGTH_LONG).show();}
                return true;
            }
        });
        web.loadUrl("file:///android_asset/local_player.html");
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK_AUDIO && chooser!=null){
            Uri uri=result==RESULT_OK && data!=null ? data.getData():null;
            chooser.onReceiveValue(uri==null?null:new Uri[]{uri});
            chooser=null;
        }
    }
    @Override protected void onPause(){
        if(web!=null){web.evaluateJavascript("document.querySelector('audio')?.pause()",null);web.onPause();}
        super.onPause();
    }
    @Override protected void onResume(){super.onResume();if(web!=null)web.onResume();}
    @Override protected void onDestroy(){
        if(chooser!=null){chooser.onReceiveValue(null);chooser=null;}
        if(web!=null){web.stopLoading();web.destroy();web=null;}
        super.onDestroy();
    }
}
