package a.br;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Via 7.7.0-compatible subscription preset catalog (URLs observed in the reference APK). */
public final class FilterPresetCatalog {
    private static final List<Preset> PRESETS;
    static {
        ArrayList<Preset> items=new ArrayList<>();
        items.add(new Preset("EasyList","General","https://easylist-downloads.adblockplus.org/easylist.txt"));
        items.add(new Preset("EasyPrivacy","Privacy","https://easylist-downloads.adblockplus.org/easyprivacy.txt"));
        items.add(new Preset("EasyList Warning Removal","Annoyances","https://easylist-downloads.adblockplus.org/antiadblockfilters.txt"));
        items.add(new Preset("EasyList Arabic","Regional","https://easylist-downloads.adblockplus.org/Liste_AR.txt"));
        items.add(new Preset("EasyList Bulgarian","Regional","https://easylist-downloads.adblockplus.org/bulgarian_list.txt"));
        items.add(new Preset("EasyList China","Regional","https://easylist-downloads.adblockplus.org/easylistchina.txt"));
        items.add(new Preset("EasyList Czech / Slovak","Regional","https://easylist-downloads.adblockplus.org/easylistczechslovak.txt"));
        items.add(new Preset("EasyList Hebrew","Regional","https://easylist-downloads.adblockplus.org/israellist.txt"));
        items.add(new Preset("EasyList Indian","Regional","https://easylist-downloads.adblockplus.org/indianlist.txt"));
        items.add(new Preset("EasyList Indonesian","Regional","https://easylist-downloads.adblockplus.org/abpindo.txt"));
        items.add(new Preset("EasyList Italian","Regional","https://easylist-downloads.adblockplus.org/easylistitaly.txt"));
        items.add(new Preset("EasyList Korean","Regional","https://easylist-downloads.adblockplus.org/koreanlist.txt"));
        items.add(new Preset("EasyList Latvian","Regional","https://easylist-downloads.adblockplus.org/latvianlist.txt"));
        items.add(new Preset("EasyList Lithuanian","Regional","https://easylist-downloads.adblockplus.org/easylistlithuania.txt"));
        items.add(new Preset("EasyList Polish","Regional","https://easylist-downloads.adblockplus.org/easylistpolish.txt"));
        items.add(new Preset("EasyList Romanian","Regional","https://easylist-downloads.adblockplus.org/rolist.txt"));
        items.add(new Preset("EasyList Vietnamese","Regional","https://easylist-downloads.adblockplus.org/abpvn.txt"));
        items.add(new Preset("AdGuard Turkish","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_13_Turkish/filter.txt"));
        items.add(new Preset("AdGuard French","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_16_French/filter.txt"));
        items.add(new Preset("AdGuard Russian","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_1_Russian/filter.txt"));
        items.add(new Preset("AdGuard German","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_6_German/filter.txt"));
        items.add(new Preset("AdGuard Japanese","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_7_Japanese/filter.txt"));
        items.add(new Preset("AdGuard Dutch","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_8_Dutch/filter.txt"));
        items.add(new Preset("AdGuard Spanish / Portuguese","AdGuard language","https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_9_Spanish/filter.txt"));
        PRESETS=Collections.unmodifiableList(items);
    }
    private FilterPresetCatalog(){}
    public static List<Preset> getAll(){return PRESETS;}
    public static final class Preset {
        public final String name,category,url;
        private Preset(String name,String category,String url){this.name=name;this.category=category;this.url=url;}
    }
}
