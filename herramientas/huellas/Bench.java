import app.rizo.player.fp.*;
import java.io.*;import java.nio.*;import java.nio.file.*;import java.util.*;
public class Bench{
  static short[] rd(Path p)throws IOException{byte[] b=Files.readAllBytes(p);short[] s=new short[b.length/2];ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s);return s;}
  public static void main(String[] a)throws Exception{
    Path D=Paths.get(a[0]);
    List<Path> db=new ArrayList<>();try(DirectoryStream<Path> ds=Files.newDirectoryStream(D.resolve("db"))){for(Path p:ds)db.add(p);}Collections.sort(db);
    FpIndex ix=new FpIndex();long t0=System.nanoTime();double audioSec=0;long ents=0;
    for(int i=0;i<db.size();i++){short[] s=rd(db.get(i));audioSec+=s.length/44100.0;
      float[] x=RizoPrint.resample(RizoPrint.fromPcm16(s,s.length),s.length,44100);
      long[] e=FpIndex.entries(RizoPrint.prints(x,RizoPrint.LIBRARY),i);ents+=e.length;ix.addMemory(e);}
    double idxMs=(System.nanoTime()-t0)/1e6;
    System.out.printf("índice: %d canciones, %.0f min, %d entradas (%.0f KB, %.1f KB por minuto), %.0f ms (%.1f ms por minuto de audio)%n",db.size(),audioSec/60,ents,ents*8/1024.0,ents*8/1024.0/(audioSec/60),idxMs,idxMs/(audioSec/60));
    // grabaciones
    List<Path> q=new ArrayList<>();try(DirectoryStream<Path> ds=Files.newDirectoryStream(D.resolve("q"))){for(Path p:ds)q.add(p);}Collections.sort(q);
    Map<String,int[]> st=new TreeMap<>();long qt=0;int fp=0,negs=0;List<String> bad=new ArrayList<>();
    for(Path p:q){String n=p.getFileName().toString().replace(".s16","");String[] k=n.split("_");
      short[] s=rd(p);long t=System.nanoTime();
      float[] x=RizoPrint.resample(RizoPrint.fromPcm16(s,s.length),s.length,16000);
      FpIndex.Match m=ix.match(RizoPrint.prints(x,RizoPrint.QUERY),null);qt+=System.nanoTime()-t;
      if(n.startsWith("neg")){negs++;if(m.confident){fp++;bad.add("FALSO "+n+" "+m);}continue;}
      int song=Integer.parseInt(k[0]);String key=k[2]+" "+k[1]+"s";int[] c=st.computeIfAbsent(key,z->new int[3]);c[1]++;
      if(m.confident&&m.song==song)c[0]++;else if(m.confident){c[2]++;bad.add("MAL "+n+" "+m);}
      else if(a.length>1)bad.add("no "+n+" "+m);}
    System.out.println("condición       aciertos   equivocadas");
    for(Map.Entry<String,int[]> e:st.entrySet())System.out.printf("%-14s %3d/%-3d %5.0f%%   %d%n",e.getKey(),e.getValue()[0],e.getValue()[1],100.0*e.getValue()[0]/e.getValue()[1],e.getValue()[2]);
    System.out.printf("canciones que NO están en la biblioteca: %d de %d dieron un resultado falso%n",fp,negs);
    System.out.printf("tiempo por búsqueda: %.1f ms%n",qt/1e6/q.size());
    for(String b:bad)System.out.println(b);
  }}
