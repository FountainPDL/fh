package com.fountainhome.streaming.ui;

import com.fountainhome.streaming.ui.theme.ThemeManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import androidx.fragment.app.Fragment;
import com.fountainhome.streaming.CrashLogger;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.service.AppPreferences;
import com.fountainhome.streaming.ui.fragment.*;
public class MainActivity extends BaseActivity {
    private int selectedTab=0;
    private int accentColor;
    @Override protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_FountainHome);
        super.onCreate(savedInstanceState);
        String prev=CrashLogger.read(this);
        if(prev.equals("No crash log yet.")){String ex=CrashLogger.exitInfo(this);if(ex!=null)prev=ex;}
        if(!prev.equals("No crash log yet.")){
            ScrollView sv=new ScrollView(this);
            LinearLayout ll=new LinearLayout(this);ll.setOrientation(LinearLayout.VERTICAL);ll.setBackgroundColor(ThemeManager.color(this, R.attr.fhBg));
            Button btn=new Button(this);btn.setText("DISMISS - OPEN APP");
            btn.setOnClickListener(v->{try{new java.io.File(getExternalFilesDir(null),"crash_log.txt").delete();}catch(Exception ignored){}launch(savedInstanceState);sv.setVisibility(View.GONE);});
            ll.addView(btn);
            TextView tv=new TextView(this);tv.setPadding(24,16,24,24);tv.setTextSize(10);tv.setTextColor(ThemeManager.color(this, R.attr.fhDanger));tv.setText(prev);
            ll.addView(tv);sv.addView(ll);setContentView(sv);return;
        }
        launch(savedInstanceState);
    }
    private void launch(Bundle s){
        try{setContentView(R.layout.activity_main);}catch(Throwable t){TextView tv=new TextView(this);tv.setText("Layout error: "+t.getMessage());tv.setTextColor(ThemeManager.color(this, R.attr.fhDanger));tv.setPadding(32,80,32,32);setContentView(tv);return;}
        accentColor=AppPreferences.getAccentColor(this);
        try{com.fountainhome.streaming.service.UpdateWorker.schedule(this);}catch(Throwable ignored){}
        try{com.fountainhome.streaming.service.UpdateChecker.promptIfNew(this,getIntent()!=null&&getIntent().getBooleanExtra(com.fountainhome.streaming.service.UpdateWorker.EXTRA,false));}catch(Throwable ignored){}
        try{com.fountainhome.streaming.ui.fragment.LibraryFragment.warm(this);}catch(Throwable ignored){}
        findViewById(R.id.nav_home).setOnClickListener(v->selectTab(0));
        findViewById(R.id.nav_movies).setOnClickListener(v->selectTab(1));
        findViewById(R.id.nav_tv).setOnClickListener(v->selectTab(2));
        findViewById(R.id.nav_anime).setOnClickListener(v->selectTab(3));
        findViewById(R.id.nav_more).setOnClickListener(v->selectTab(4));
        findViewById(R.id.nav_library).setOnClickListener(v->selectTab(5));
        if(s==null)selectTab(AppPreferences.getStartTab(this));else applyTabColors(selectedTab);
        askNotificationPermission();
        handleIntent(getIntent());
    }
    @Override protected void onNewIntent(android.content.Intent intent){super.onNewIntent(intent);setIntent(intent);handleIntent(intent);}
    /** Opened from a download notification: jump to More > Offline. */
    private void handleIntent(android.content.Intent intent){
        if(intent!=null&&intent.getBooleanExtra("open_offline",false)){
            intent.removeExtra("open_offline");
            com.fountainhome.streaming.ui.fragment.LibraryFragment.pendingFilter="Downloaded";
            selectTab(5);
        }
    }
    /** Android 13+: without this the download notifications are never shown. */
    private void askNotificationPermission(){
        if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},77);
        }
    }
    /** Tabs are kept alive (shown/hidden, not rebuilt) so lists, scroll position and loaded data survive switching. */
    @Override protected void onNewIntent(android.content.Intent i){super.onNewIntent(i);setIntent(i);try{if(i!=null&&i.getBooleanExtra(com.fountainhome.streaming.service.UpdateWorker.EXTRA,false))com.fountainhome.streaming.service.UpdateChecker.promptIfNew(this,true);}catch(Throwable ignored){}}
    @Override protected void onResume(){super.onResume();try{com.fountainhome.streaming.service.UpdateChecker.resumePending(this);com.fountainhome.streaming.service.UpdateChecker.promptIfNew(this);}catch(Throwable ignored){}}
    public void selectTab(int tab){
        try{
            // tapping the tab you are already on does nothing (it used to rebuild the page)
            androidx.fragment.app.Fragment already=getSupportFragmentManager().findFragmentByTag("tab"+tab);
            if(tab==selectedTab&&already!=null&&already.isVisible()&&getSupportFragmentManager().getBackStackEntryCount()==0)return;
        }catch(Throwable ignored){}
        selectedTab=tab;
        try{
            androidx.fragment.app.FragmentManager fm=getSupportFragmentManager();
            // leave any sub-page (Offline, Settings...) that was pushed on top of a tab
            fm.popBackStackImmediate(null,androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
            androidx.fragment.app.FragmentTransaction t=fm.beginTransaction().setReorderingAllowed(true);
            String want="tab"+tab;
            Fragment target=fm.findFragmentByTag(want);
            for(int i=0;i<6;i++){
                Fragment f=fm.findFragmentByTag("tab"+i);
                if(f!=null&&i!=tab)t.hide(f);
            }
            if(target==null){
                switch(tab){case 1:target=new MoviesFragment();break;case 2:target=new TVFragment();break;case 3:target=new AnimeFragment();break;case 4:target=new MoreFragment();break;case 5:target=new com.fountainhome.streaming.ui.fragment.LibraryFragment();break;default:target=new HomeFragment();break;}
                t.add(R.id.fragment_container,target,want);
            }else t.show(target);
            t.commitAllowingStateLoss();
        }catch(Throwable t){Toast.makeText(this,"Error: "+t.getMessage(),Toast.LENGTH_LONG).show();}
        applyTabColors(tab);
    }
    public void applyAccent(){accentColor=AppPreferences.getAccentColor(this);applyTabColors(selectedTab);}
    private void applyTabColors(int active){
        int[][]tabs={{R.id.icon_home,R.id.label_home},{R.id.icon_movies,R.id.label_movies},{R.id.icon_tv,R.id.label_tv},{R.id.icon_anime,R.id.label_anime},{R.id.icon_more,R.id.label_more},{R.id.icon_library,R.id.label_library}};
        for(int i=0;i<tabs.length;i++){int color=(i==active)?accentColor:ThemeManager.color(this, R.attr.fhTextDim);try{((android.widget.ImageView)findViewById(tabs[i][0])).setColorFilter(color);((android.widget.TextView)findViewById(tabs[i][1])).setTextColor(color);}catch(Exception ignored){}}
    }
}
