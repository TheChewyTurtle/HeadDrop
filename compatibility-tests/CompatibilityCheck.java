import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import me.rrs.headdrop.HeadDrop;
import me.rrs.headdrop.database.EntityHead;
import me.rrs.headdrop.listener.HeadGUI;
import me.rrs.headdrop.util.SkullCreator;
import java.util.UUID;
public class CompatibilityCheck extends JavaPlugin {
 public void onEnable() { Bukkit.getScheduler().runTask(this, () -> {
  try {
   if (!HeadDrop.getInstance().isEnabled()) throw new AssertionError("HeadDrop disabled");
   int count=0;
   for (EntityHead head: EntityHead.values()) {
    ItemStack item=SkullCreator.createSkullWithBase64(head.getHeadHash(),UUID.randomUUID());
    SkullMeta meta=(SkullMeta)item.getItemMeta();
    if(meta.getOwnerProfile()==null || meta.getOwnerProfile().getTextures().getSkin()==null) throw new AssertionError(head.name());
    ItemStack restored=ItemStack.deserializeBytes(item.serializeAsBytes());
    if(!item.isSimilar(restored)) throw new AssertionError("roundtrip "+head.name());
    head.getSkull(); count++;
   }
   if(new HeadGUI().getInventory().getSize()!=54) throw new AssertionError("GUI");
   String uuid=UUID.randomUUID().toString();
   HeadDrop.getInstance().getDatabase().updateDataByUuid(uuid,"CompatTest",7);
   if(HeadDrop.getInstance().getDatabase().getDataByUuid(uuid)!=7) throw new AssertionError("database");
   if(Bukkit.getPluginCommand("headdrop")==null || Bukkit.getPluginCommand("head")==null) throw new AssertionError("commands");
   getLogger().info("COMPATIBILITY PASS "+Bukkit.getMinecraftVersion()+" textures/roundtrips="+count+" GUI database commands");
  } catch(Throwable e) {getLogger().severe("COMPATIBILITY FAIL");e.printStackTrace();}
  finally {Bukkit.getScheduler().runTaskLater(this, Bukkit::shutdown, 100L);}
 }); }
}
