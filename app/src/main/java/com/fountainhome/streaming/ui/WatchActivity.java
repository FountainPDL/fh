package com.fountainhome.streaming.ui;

import com.fountainhome.streaming.ui.theme.ThemeManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.*;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.fountainhome.streaming.R;
import com.fountainhome.streaming.api.Models;
import com.fountainhome.streaming.databinding.ActivityWatchBinding;
import com.fountainhome.streaming.download.DownloadManager2;
import com.fountainhome.streaming.service.*;
import com.fountainhome.streaming.ui.adapter.*;
import com.fountainhome.streaming.player.EmbedPlayerActivity;
import com.fountainhome.streaming.ui.viewmodel.*;
import com.fountainhome.streaming.ui.viewmodel.WatchViewModel;
import java.util.ArrayList;
import java.util.List;
public class WatchActivity extends BaseActivity {
    private ActivityWatchBinding b;private WatchViewModel vm;private ContentItem item;
    private boolean offline=false,userSaved=false;private String type;private int tmdbId,selSeason=1,selEpisode=1;
    private List<Models.Episode> eps=new ArrayList<>(),filteredEps=new ArrayList<>();
    @Override protected void onCreate(Bundle s){
        super.onCreate(s);b=ActivityWatchBinding.inflate(getLayoutInflater());setContentView(b.getRoot());
        type=getIntent().getStringExtra("type");tmdbId=getIntent().getIntExtra("id",0);
        vm=new ViewModelProvider(this).get(WatchViewModel.class);
        vm.getLoading().observe(this,l->b.loadingView.setVisibility(l?View.VISIBLE:View.GONE));
        vm.getContent().observe(this,ci->{if(ci==null)return;item=ci;populate(ci);});
        vm.getSeason().observe(this,sd->{if(sd==null)return;eps=sd.episodes!=null?sd.episodes:new ArrayList<>();filteredEps=new ArrayList<>(eps);populateEps(filteredEps);});
        vm.getSimilar().observe(this,items->{if(items==null||items.isEmpty()){b.similarSection.setVisibility(View.GONE);return;}b.similarSection.setVisibility(View.VISIBLE);ContentAdapter a=new ContentAdapter(sim->{Intent i=new Intent(this,WatchActivity.class);i.putExtra("type",sim.mediaType);i.putExtra("id",sim.id);startActivity(i);}).fixedWidthDp(115);b.similarRv.setLayoutManager(new LinearLayoutManager(this,LinearLayoutManager.HORIZONTAL,false));b.similarRv.setAdapter(a);a.submitList(items);});
        vm.getOfflineMode().observe(this,off->{offline=off!=null&&off;if(item!=null)populateMeta(item);});
        vm.getSaveState().observe(this,st->{
            if(st==null)return;
            switch(st){
                case WatchViewModel.SAVE_BUSY:b.downloadBtn.setImageResource(R.drawable.ic_refresh);b.downloadBtn.setAlpha(0.6f);break;
                case WatchViewModel.SAVE_DONE:b.downloadBtn.setImageResource(R.drawable.ic_check);b.downloadBtn.setAlpha(1f);if(userSaved){userSaved=false;Toast.makeText(this,"Saved for offline \u2014 find it under More > Offline",Toast.LENGTH_LONG).show();}break;
                case WatchViewModel.SAVE_FAILED:b.downloadBtn.setImageResource(R.drawable.ic_download);b.downloadBtn.setAlpha(1f);if(userSaved){userSaved=false;Toast.makeText(this,"Could not save. Check your connection and try again.",Toast.LENGTH_LONG).show();}break;
                default:b.downloadBtn.setImageResource(R.drawable.ic_download);b.downloadBtn.setAlpha(1f);
            }
        });
        b.backBtn.setOnClickListener(v->finish());vm.load(type,tmdbId);
    }
    private void populateMeta(ContentItem ci){
        StringBuilder m=new StringBuilder();if(!ci.year().isEmpty())m.append(ci.year());if(ci.runtime>0)m.append(" \u00b7 ").append(ci.runtime).append("m");if(ci.rating>0)m.append(" \u00b7 \u2605").append(String.format("%.1f",ci.rating));if("tv".equals(type)&&ci.numberOfSeasons>0)m.append(" \u00b7 ").append(ci.numberOfSeasons).append(" seasons");
        if(offline)m.append(" \u00b7 Offline copy");
        b.metaText.setText(m);
    }
    private void populate(ContentItem ci){
        Glide.with(this).load(OfflineStore.image(this,ci.backdropPath,"w780")).apply(new RequestOptions().diskCacheStrategy(DiskCacheStrategy.ALL)).centerCrop().into(b.backdropImage);
        Glide.with(this).load(OfflineStore.image(this,ci.posterPath,"w500")).apply(new RequestOptions().diskCacheStrategy(DiskCacheStrategy.ALL)).centerCrop().into(b.posterImage);
        final String pp = ci.posterPath, pt = ci.displayTitle();
        b.posterImage.setOnClickListener(v -> PosterActivity.open(this, pp, pt));
        b.titleText.setText(ci.displayTitle());
        populateMeta(ci);
        if(ci.overview!=null){b.overviewText.setText(ci.overview);b.overviewText.setVisibility(View.VISIBLE);}
        if("tv".equals(type))loadNextEpisode();
        if(!"tv".equals(type)){
            String rel=futureRelease(ci.releaseDate);
            if(rel!=null)showNotReleased(rel);
            else try{setupMovieRow(ci);}catch(Throwable t){android.util.Log.w("Watch","movie row",t);}
        }
        if("tv".equals(type)){b.tvSection.setVisibility(View.VISIBLE);setupSeasons(WatchViewModel.releasedSeasons(ci));vm.loadSeason(tmdbId,selSeason);b.epSearchBar.setVisibility(View.VISIBLE);if(!searchWired&&(searchWired=true))b.epSearchBar.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int t){}public void onTextChanged(CharSequence s,int a,int b,int c){filterEps(s.toString());}public void afterTextChanged(Editable s){}});}
        String[]srcs={"VidSrc","VidLink","VidCore","VidRock","VIDEASY","VidFast","VidKing","111Movies","Peachify","SuperFlix","VidNest","2Embed","AutoEmbed","SuperEmbed VIP","SuperEmbed"};
        ArrayAdapter<String>sa=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,srcs);sa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);b.sourceSpinner.setAdapter(sa);
        String pref=AppPreferences.getSource(this);for(int i=0;i<srcs.length;i++)if(srcs[i].equals(pref)){b.sourceSpinner.setSelection(i);break;}
        b.sourceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?>p,View v,int pos,long id){AppPreferences.setSource(WatchActivity.this,srcs[pos]);}public void onNothingSelected(AdapterView<?>p){}});
        refreshBtns(ci);updateStatusBadge(ci);
        b.statusBtn.setOnClickListener(v->showStatusDialog(ci));
        b.favoriteBtn.setOnClickListener(v->{LibraryManager.toggleFavorite(this,ci);refreshBtns(ci);Toast.makeText(this,LibraryManager.isIn(this,ci.id,ci.mediaType,LibraryManager.FAVORITES)?"Added to favorites":"Removed",Toast.LENGTH_SHORT).show();});
        b.watchlistBtn.setOnClickListener(v->{boolean in=LibraryManager.isIn(this,ci.id,ci.mediaType,LibraryManager.WATCHLIST);if(in)LibraryManager.remove(this,ci.id,ci.mediaType,LibraryManager.WATCHLIST);else LibraryManager.add(this,ci,LibraryManager.WATCHLIST);refreshBtns(ci);});
        b.downloadBtn.setOnClickListener(v->{Integer st=vm.getSaveState().getValue();if(st!=null&&st==WatchViewModel.SAVE_DONE){new AlertDialog.Builder(this).setMessage("Remove the saved offline copy of this page?").setPositiveButton("Remove",(d,w)->vm.removeOffline()).setNegativeButton("Cancel",null).show();}else{userSaved=true;Toast.makeText(this,"Saving page for offline\u2026",Toast.LENGTH_SHORT).show();vm.saveOffline();}});
        b.shareBtn.setOnClickListener(v->{Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,ci.displayTitle()+" — Fountain Home");startActivity(Intent.createChooser(i,"Share via"));});
        b.playBtn.setOnClickListener(v->openPlayer(ci));
        long pos=WatchProgress.get(this,tmdbId,type,selSeason,selEpisode);
        if(pos>10000&&("tv".equals(type)||futureRelease(ci.releaseDate)==null)){b.resumeBtn.setVisibility(View.VISIBLE);b.resumeBtn.setOnClickListener(v->openPlayer(ci));}
        b.downloadMovieBtn.setOnClickListener(v->startDownload(ci,selSeason,selEpisode));
        if("tv".equals(type)){b.episodeMenuBtn.setVisibility(View.VISIBLE);b.episodeMenuBtn.setOnClickListener(v->showMenu(ci));}
    }
    /** The release date to show ("12 Mar 2027") when the movie is not out yet, otherwise null. */
    private static String futureRelease(String date){
        try{
            if(date==null||date.length()<10)return null;
            java.text.SimpleDateFormat df=new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.US);
            java.util.Date d=df.parse(date.substring(0,10));
            if(d==null||!d.after(new java.util.Date()))return null;
            return new java.text.SimpleDateFormat("d MMM yyyy",java.util.Locale.getDefault()).format(d);
        }catch(Throwable t){return null;}
    }
    /** Nothing to play yet: hide the play and download buttons and say when it comes out. */
    private void showNotReleased(String when){
        b.playBtn.setVisibility(View.GONE);b.resumeBtn.setVisibility(View.GONE);
        b.downloadMovieBtn.setVisibility(View.GONE);b.tvSection.setVisibility(View.GONE);
        b.trackText.setText("Not released yet  \u00B7  Releases "+when);
        b.trackText.setVisibility(View.VISIBLE);
    }
    /** Movies get the same layout as a series: one row, like an episode, with play and download. */
    private void setupMovieRow(ContentItem ci){
        b.downloadMovieBtn.setVisibility(View.GONE);
        b.tvSection.setVisibility(View.VISIBLE);
        android.view.ViewParent sp=b.seasonButtonsContainer.getParent();if(sp instanceof View)((View)sp).setVisibility(View.GONE);
        Models.Episode e=new Models.Episode();e.episode_number=1;e.name=ci.displayTitle();e.runtime=ci.runtime;e.still_path=ci.backdropPath!=null?ci.backdropPath:ci.posterPath;
        eps=new ArrayList<>();eps.add(e);
        EpisodeAdapter a=new EpisodeAdapter(eps,(ep,num)->openPlayer(ci),(ep,num)->startDownload(ci,1,1),tmdbId,"movie",1,this);
        b.episodeListRv.setLayoutManager(new LinearLayoutManager(this));b.episodeListRv.setAdapter(a);
    }
    private void filterEps(String q){filteredEps.clear();if(q.isEmpty()){filteredEps.addAll(eps);}else{try{int n=Integer.parseInt(q.trim());for(Models.Episode ep:eps)if(ep.episode_number==n||String.valueOf(ep.episode_number).contains(q.trim()))filteredEps.add(ep);}catch(Exception e){for(Models.Episode ep:eps)if(ep.name!=null&&ep.name.toLowerCase().contains(q.toLowerCase()))filteredEps.add(ep);}}populateEps(filteredEps);}
    private void showStatusDialog(ContentItem ci){String[]opts={"Planning to Watch","Watching","Watched","Dropped","Remove Status"};new AlertDialog.Builder(this).setTitle("Set Status").setItems(opts,(d,w)->{String[]keys={AppPreferences.STATUS_PLAN,AppPreferences.STATUS_WATCH,AppPreferences.STATUS_DONE,AppPreferences.STATUS_DROP,AppPreferences.STATUS_NONE};AppPreferences.setItemStatus(this,ci.id,ci.mediaType,keys[w]);updateStatusBadge(ci);if(w==0)LibraryManager.add(this,ci,LibraryManager.WATCHLIST);Toast.makeText(this,"Status: "+opts[w],Toast.LENGTH_SHORT).show();}).show();}
    private void updateStatusBadge(ContentItem ci){String status=AppPreferences.getItemStatus(this,ci.id,ci.mediaType);b.statusBtn.setText(ThemeManager.statusLabel(status));b.statusBtn.setTextColor(ThemeManager.statusColor(this,status));}
    private void setupSeasons(final List<Integer> nums){b.seasonButtonsContainer.removeAllViews();int ac=AppPreferences.getAccentColor(this);if(!nums.contains(selSeason))selSeason=nums.get(0);for(final int sn:nums){TextView btn=new TextView(this);btn.setText("S"+sn);btn.setPadding(28,14,28,14);btn.setTextColor(sn==selSeason?ac:ThemeManager.color(this, R.attr.fhTextDim));btn.setTextSize(13);btn.setOnClickListener(v->{selSeason=sn;selEpisode=1;vm.loadSeason(tmdbId,sn);setupSeasons(nums);});b.seasonButtonsContainer.addView(btn);}
        b.seasonButtonsContainer.addView(com.fountainhome.streaming.download.DownloadAll.button(this,ac,v->{List<Integer> all=new ArrayList<>();for(Models.Episode e:eps)all.add(e.episode_number);if(all.isEmpty()){Toast.makeText(this,"Episodes are still loading",Toast.LENGTH_SHORT).show();return;}com.fountainhome.streaming.download.DownloadAll.ask(this,item,selSeason,all);}));}
    private void populateEps(List<Models.Episode>list){EpisodeAdapter a=new EpisodeAdapter(list,(ep,num)->{selEpisode=num;openPlayer(item);},(ep,num)->startDownload(item,selSeason,num),tmdbId,type,selSeason,this).setOnChanged(this::refreshTracking).setLimit(30);b.episodeListRv.setLayoutManager(new LinearLayoutManager(this));b.episodeListRv.setAdapter(a);a.attachMore(b.episodeListRv).loadDownloads();com.fountainhome.streaming.download.PickBar.attach(this,a,item,selSeason);refreshTracking();}
    private final com.fountainhome.streaming.ui.Countdown countdown=new com.fountainhome.streaming.ui.Countdown();
    @Override protected void onResume(){super.onResume();refreshTracking();if(b.episodeListRv.getAdapter() instanceof EpisodeAdapter)((EpisodeAdapter)b.episodeListRv.getAdapter()).loadDownloads();}
    @Override protected void onDestroy(){countdown.stop();super.onDestroy();}
    /** Watched / watching / not watched for the season on screen. */
    private int trackGen=0;
    private boolean searchWired=false;
    private void refreshTracking(){
        if(!"tv".equals(type)&&item!=null&&futureRelease(item.releaseDate)!=null)return;   // keeps the "Releases …" line
        if(!"tv".equals(type)||eps==null||eps.isEmpty()){b.trackText.setVisibility(View.GONE);return;}
        final int gen=++trackGen;
        final List<Models.Episode> snap=new ArrayList<>(eps);
        final int season=selSeason,id=tmdbId;final String t=type;final android.content.Context app=getApplicationContext();
        new Thread(()->{
            java.util.Set<String> prog=WatchProgress.inProgress(app,id,t);
            int w=0,g=0,n=0;
            for(Models.Episode e:snap){int num=e.episode_number;
                if(com.fountainhome.streaming.service.EpisodeTracker.isWatched(app,id,t,season,num))w++;
                else if(prog.contains(season+":"+num))g++;else n++;}
            final String text="Season "+season+":  Watched "+w+"  \u00B7  Watching "+g+"  \u00B7  Not watched "+n;
            runOnUiThread(()->{if(isDestroyed()||gen!=trackGen)return;b.trackText.setText(text);b.trackText.setVisibility(View.VISIBLE);});
        },"fh-track").start();
    }
    private void loadNextEpisode(){
        new Thread(()->{try{
            Models.TVDetail d=com.fountainhome.streaming.api.TMDBClient.get().getTVDetail(tmdbId,"").execute().body();
            if(d==null||d.next_episode_to_air==null||d.next_episode_to_air.air_date==null)return;
            java.text.SimpleDateFormat df=new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.US);df.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            final long at=df.parse(d.next_episode_to_air.air_date).getTime()/1000;
            final String label="S"+d.next_episode_to_air.season_number+"E"+d.next_episode_to_air.episode_number;
            runOnUiThread(()->{if(!isDestroyed())countdown.start(b.countdownText,label,at);});
        }catch(Throwable ignored){}},"fh-next").start();
    }
    private void showMenu(ContentItem ci){Dialog d=new Dialog(this,R.style.Theme_FountainHome);d.requestWindowFeature(Window.FEATURE_NO_TITLE);d.setContentView(R.layout.dialog_episode_menu);if(d.getWindow()!=null)d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);RecyclerView rv=d.findViewById(R.id.episodes_rv);rv.setLayoutManager(new LinearLayoutManager(this));EpisodeAdapter a=new EpisodeAdapter(eps,(ep,num)->{selEpisode=num;openPlayer(ci);d.dismiss();},(ep,num)->startDownload(ci,selSeason,num),tmdbId,type,selSeason,this).setOnChanged(this::refreshTracking);rv.setAdapter(a);((TextView)d.findViewById(R.id.dialog_title)).setText(ci.displayTitle()+" — S"+selSeason);d.show();}
    private void startDownload(ContentItem ci,int season,int episode){
        if(ci==null)return;
        com.fountainhome.streaming.download.QualityPicker.choose(this,q->{DownloadManager2.enqueue(this,ci,season,episode,q);Toast.makeText(this,"Download queued \u2014 see More > Offline",Toast.LENGTH_LONG).show();});
    }
    private void openPlayer(ContentItem ci){
        com.fountainhome.streaming.download.DownloadItem got=com.fountainhome.streaming.download.DownloadManager2.completed(this,tmdbId,type,"movie".equals(type)?0:selSeason,"movie".equals(type)?0:selEpisode);
        if(got!=null){com.fountainhome.streaming.download.ExternalPlayers.play(this,got);return;}
        Intent i=new Intent(this,EmbedPlayerActivity.class);i.putExtra("type",type);i.putExtra("id",tmdbId);i.putExtra("imdbId",ci.imdbId!=null?ci.imdbId:"");i.putExtra("title",ci.displayTitle());i.putExtra("posterPath",ci.posterPath!=null?ci.posterPath:"");i.putExtra("backdropPath",ci.backdropPath!=null?ci.backdropPath:"");i.putExtra("rating",ci.rating);i.putExtra("season",selSeason);i.putExtra("episode",selEpisode);i.putExtra("total_episodes",eps.size());i.putExtra("total_seasons",WatchViewModel.releasedSeasons(ci).get(WatchViewModel.releasedSeasons(ci).size()-1));
        if(AppPreferences.getBuiltinWebPlayer(this)){
            Intent p=new Intent(this,com.fountainhome.streaming.player.OfflinePlayerActivity.class);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_KIND,"web");
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_TYPE,type);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_ANIME_ID,tmdbId);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_IMDB,ci.imdbId!=null?ci.imdbId:"");
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_TITLE,ci.displayTitle());
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_POSTER,ci.posterPath);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_BACKDROP,ci.backdropPath);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_RATING,ci.rating);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_SEASON,selSeason);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_EPISODE,"movie".equals(type)?1:selEpisode);
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_STREAM_TOTAL,"movie".equals(type)?1:eps.size());
            p.putExtra(com.fountainhome.streaming.player.OfflinePlayerActivity.EXTRA_FALLBACK,i);
            startActivity(p);
        }else startActivity(i);
        LibraryManager.updateProgress(this,ci,selSeason,selEpisode,WatchProgress.get(this,tmdbId,type,selSeason,selEpisode));if(AppPreferences.STATUS_NONE.equals(AppPreferences.getItemStatus(this,ci.id,ci.mediaType)))AppPreferences.setItemStatus(this,ci.id,ci.mediaType,AppPreferences.STATUS_WATCH);}
    private void refreshBtns(ContentItem ci){boolean fav=LibraryManager.isIn(this,ci.id,ci.mediaType,LibraryManager.FAVORITES);boolean wl=LibraryManager.isIn(this,ci.id,ci.mediaType,LibraryManager.WATCHLIST);b.favoriteBtn.setAlpha(fav?1f:0.4f);b.watchlistBtn.setAlpha(wl?1f:0.4f);}
}
