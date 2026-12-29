package a.br;

import org.junit.Test;
import java.util.HashSet;
import static org.junit.Assert.*;

public class FilterPresetCatalogTest {
    @Test public void allViaObservedPresetsHaveValidUniqueUrls(){
        HashSet<String> urls=new HashSet<>();
        for(FilterPresetCatalog.Preset preset:FilterPresetCatalog.getAll()){
            assertTrue(preset.name,SubscriptionUrlPolicy.isValidUrl(preset.url));
            assertTrue(preset.name,urls.add(preset.url));
        }
    }
    @Test public void includesGeneralPrivacyAndRegionalLists(){
        assertTrue(FilterPresetCatalog.getAll().stream().anyMatch(p->p.name.equals("EasyList")));
        assertTrue(FilterPresetCatalog.getAll().stream().anyMatch(p->p.name.equals("EasyPrivacy")));
        assertTrue(FilterPresetCatalog.getAll().stream().anyMatch(p->p.name.equals("EasyList Arabic")));
        assertTrue(FilterPresetCatalog.getAll().stream().anyMatch(p->p.name.equals("AdGuard Turkish")));
    }
}
