package me.rrs.headdrop;
import java.io.*;
import java.nio.file.*;
import java.util.logging.*;
import dev.dejvokep.boostedyaml.YamlDocument;
public class HeadDrop {
 private final File folder;
 public HeadDrop(File folder) { this.folder=folder; }
 public File getDataFolder() { return folder; }
 public Logger getLogger() { return Logger.getLogger("Audit"); }
 public InputStream getResource(String name) { return getClass().getClassLoader().getResourceAsStream(name); }
 public YamlDocument getConfiguration() { try { return YamlDocument.create(new File(folder,"config.yml")); } catch(IOException e) { throw new RuntimeException(e); } }
 public void saveResource(String name, boolean replace) {
  try (InputStream in=getClass().getClassLoader().getResourceAsStream(name)) {
   if(in==null) throw new IllegalArgumentException("Missing resource: "+name);
   Path dest=folder.toPath().resolve(name); Files.createDirectories(dest.getParent()); Files.copy(in,dest);
  } catch(IOException e) { throw new RuntimeException(e); }
 }
}
