import app.rizo.player.fp.*;import java.nio.*;import java.nio.file.*;import java.util.*;
public class Scores{public static void main(String[] a)throws Exception{Path D=Paths.get(a[0]);int libPps=Integer.parseInt(a[1]),libFan=Integer.parseInt(a[2]),qPps=Integer.parseInt(a[3]),qFan=Integer.parseInt(a[4]);
 RizoPrint.Density L=new RizoPrint.Density(libPps,libFan),Q=new RizoPrint.Density(qPps,qFan);
 List<Path> db=new ArrayList<>();for(Path p:Files.newDirectoryStream(D.resolve("db")))db.add(p);Collections.sort(db);FpIndex ix=new FpIndex();long ents=0;
 for(int i=0;i<db.size();i++){short[] s=Bench.rd(db.get(i));if(s.length==0)continue;float[] x=RizoPrint.resample(RizoPrint.fromPcm16(s,s.length),s.length,44100);long[] e=FpIndex.entries(RizoPrint.prints(x,L),i);ents+=e.length;ix.addMemory(e);}
 List<Path> q=new ArrayList<>();for(Path p:Files.newDirectoryStream(D.resolve("q")))q.add(p);Collections.sort(q);
 List<int[]> pos=new ArrayList<>(),neg=new ArrayList<>();
 for(Path p:q){String n=p.getFileName().toString().replace(".s16","");short[] s=Bench.rd(p);float[] x=RizoPrint.resample(RizoPrint.fromPcm16(s,s.length),s.length,16000);FpIndex.Match m=ix.match(RizoPrint.prints(x,Q),null);
  if(n.startsWith("neg"))neg.add(new int[]{m.score,m.second,Integer.parseInt(n.split("_")[1])});else{int song=Integer.parseInt(n.split("_")[0]);pos.add(new int[]{m.song==song?m.score:0,m.song==song?m.second:m.score,Integer.parseInt(n.split("_")[1])});}}
 int negMax=0;for(int[] v:neg)negMax=Math.max(negMax,v[0]);
 System.out.printf("canciones %d, lib %d/%d q %d/%d: %.1f KB/min. negativas: puntaje máximo %d%n",db.size(),libPps,libFan,qPps,qFan,ents*8/1024.0/(88*5),negMax);
 int[][] grid={{8,2.0f>0?20:0},{10,0},{12,0}};
 for(int ms:new int[]{10,12,15})for(double r:new double[]{2.0,2.5,3.0}){int fp=0;for(int[] v:neg)if(v[0]>=ms&&v[0]>=r*Math.max(1,v[1]))fp++;int[] ok=new int[13],tot=new int[13];
   for(int[] v:pos){tot[v[2]]++;if(v[0]>=ms&&v[0]>=r*Math.max(1,v[1]))ok[v[2]]++;}
   System.out.printf("  min %2d ratio %.1f -> 5s %.0f%%  8s %.0f%%  12s %.0f%%   falsos %d%n",ms,r,100.0*ok[5]/tot[5],100.0*ok[8]/tot[8],100.0*ok[12]/tot[12],fp);}
}}
