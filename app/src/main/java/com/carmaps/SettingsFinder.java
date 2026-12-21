package com.carmaps;

import android.app.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Index only labels. Never include field values, credentials, status messages or recent trips. */
final class SettingsFinder {
    private static final class Entry {
        final String label;
        final int tab;
        final View target;
        final View card;
        Entry(String label,int tab,View target,View card){
            this.label=label;
            this.tab=tab;
            this.target=target;
            this.card=card;
        }
    }
    private final List<Entry> entries=new ArrayList<>();
    void add(String label,int tab,View target,View card) {
        entries.add(new Entry(label,tab,target,card));
    }

    void show(Activity owner,String[] tabs,ScrollView scroll,java.util.function.IntConsumer open) {
        LinearLayout box=new LinearLayout(owner);
        box.setOrientation(LinearLayout.VERTICAL);
        SearchView field=new SearchView(owner);
        field.setIconifiedByDefault(false);
        field.setQueryHint("Try Spotify, speed or battery");
        box.addView(field);
        ListView list=new ListView(owner);
        box.addView(list,new LinearLayout.LayoutParams(-1,(int)(owner.getResources().getDisplayMetrics().heightPixels*.45)));
        ArrayAdapter<String> rows=new ArrayAdapter<>(owner,android.R.layout.simple_list_item_1);
        list.setAdapter(rows);
        List<Entry> visible=new ArrayList<>();
        SearchView.OnQueryTextListener filter=new SearchView.OnQueryTextListener() {
            public boolean onQueryTextChange(String input) {
                visible.clear();
                rows.setNotifyOnChange(false);
                rows.clear();
                String query=input.toLowerCase(Locale.ROOT).trim();
                for(Entry e:entries){
                    if(e.card.getVisibility()==View.GONE && e.card.getTag()==null)continue;
                    String title=tabs[e.tab]+"  ·  "+e.label;
                    if(title.toLowerCase(Locale.ROOT).contains(query)){
                        rows.add(title);
                        visible.add(e);
                    }
                }
                if(visible.isEmpty()) rows.add("No matching settings");
                rows.notifyDataSetChanged();
                return true;
            }
            public boolean onQueryTextSubmit(String q){ field.clearFocus();return true; }
        };
        field.setOnQueryTextListener(filter);
        filter.onQueryTextChange("");
        AlertDialog dialog=new AlertDialog.Builder(owner).setView(box).setNegativeButton("Close",null).create();
        list.setOnItemClickListener((parent,v,index,id)->{
            if(index>=visible.size()) return;
            Entry e=visible.get(index);
            dialog.dismiss();
            open.accept(e.tab);
            if(e.card.getVisibility()==View.GONE && e.card.getTag() instanceof View)
                ((View)e.card.getTag()).performClick();
            scroll.post(()->{
                android.graphics.Rect bounds=new android.graphics.Rect();
                e.target.getDrawingRect(bounds);
                scroll.offsetDescendantRectToMyCoords(e.target,bounds);
                scroll.scrollTo(0,Math.max(0,scroll.getScrollY()+bounds.top-20));
            });
        });
        dialog.show();
    }
}
