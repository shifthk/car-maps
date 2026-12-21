package com.carmaps;

import android.content.Context;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.*;
import java.util.concurrent.*;

final class PlayerStrip extends LinearLayout {
    private final ImageView cover;
    private final TextView title, artist, play;
    private final Prefs prefs;
    private final ExecutorService controls=Executors.newSingleThreadExecutor();
    private boolean playing,busy;

    PlayerStrip(Context context,Prefs prefs) {
        super(context);
        this.prefs=prefs;
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(10),0,dp(6),0);
        cover=new ImageView(context);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(cover,dp(44),dp(44));
        LinearLayout labels=new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        labels.setPadding(dp(10),0,dp(4),0);
        title=label(15);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        artist=label(12);
        labels.addView(title);
        labels.addView(artist);
        addView(labels,new LayoutParams(0,-2,1));
        control("◀","Previous track","previous");
        play=control("▶","Play","toggle");
        control("▶▶","Next track","next");
        bind(null,null);
    }

    private int dp(int v){return Math.round(getResources().getDisplayMetrics().density*v);}
    private TextView label(int size){
        TextView v=new TextView(getContext());
        v.setTextColor(0xFFFFFFFF);
        v.setTextSize(size);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }
    private TextView control(String text,String hint,String command){
        TextView button=label(16);
        button.setGravity(Gravity.CENTER);
        button.setText(text);
        button.setContentDescription(hint);
        button.setOnClickListener(v->send(command.equals("toggle")?(playing?"pause":"play"):command));
        addView(button,dp(48),dp(48));
        return button;
    }

    private void send(String command){
        if(busy || controls.isShutdown())return;
        busy=true;
        setAlpha(.65f);
        controls.execute(()->{
            boolean ok=Spotify.playback(getContext(),prefs,command);
            post(()->{
                busy=false;
                setAlpha(1f);
                if(!ok) Toast.makeText(getContext(),"Check Spotify sign-in and active playback device",Toast.LENGTH_SHORT).show();
                else if(command.equals("play") || command.equals("pause")) state(command.equals("play"));
            });
        });
    }
    private void state(boolean on){
        playing=on;
        play.setText(on?"Ⅱ":"▶");
        play.setContentDescription(on?"Pause":"Play");
    }
    void bind(Spotify.Track track,Bitmap art){
        cover.setImageBitmap(art);
        cover.setVisibility(art==null?GONE:VISIBLE);
        title.setText(track==null?"Spotify":track.title);
        artist.setText(track==null?"Open Spotify to start playback":track.artist);
        artist.setTextColor(prefs.accent(true));
        state(track!=null && track.playing);
    }
    void release(){controls.shutdownNow();}
}
