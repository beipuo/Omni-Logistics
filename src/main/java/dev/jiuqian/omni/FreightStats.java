package dev.jiuqian.omni;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.TreeMap;

/** Server-thread rolling acceptance totals. No packet is sent per operation. */
final class FreightStats {
    private TreeMap<Long,BigInteger[]> data;
    private long lastSecond=Long.MIN_VALUE;
    private BigInteger[] current;
    final String[] reason={"idle","idle","idle","idle"};

    private static BigInteger[] empty(){
        var row=new BigInteger[Matrix.MEDIA];
        Arrays.fill(row,BigInteger.ZERO);
        return row;
    }
    void accept(long tick,int kind,BigInteger moved){
        reason[kind]="moving";
        long sec=tick/20;
        if(lastSecond!=sec){
            if(data==null)data=new TreeMap<>();
            if(lastSecond>sec)data.clear();
            while(!data.isEmpty()&&data.firstKey()<sec-119)data.pollFirstEntry();
            current=empty();
            data.put(sec,current);lastSecond=sec;
        }
        current[kind]=current[kind].add(moved);
    }
    void reset(){lastSecond=Long.MIN_VALUE;current=null;data=null;Arrays.fill(reason,"idle");}
    BigInteger[][] totals(long tick){
        long sec=tick/20;
        BigInteger[][] result={empty(),empty(),empty()};
        if(data==null)return result;
        int[] times={30,60,120};
        for(var e:data.tailMap(sec-119,true).entrySet()){
            long age=sec-e.getKey();
            if(age<0)continue;
            for(int w=0;w<3;w++)if(age<times[w])
                for(int k=0;k<4;k++)result[w][k]=result[w][k].add(e.getValue()[k]);
        }
        return result;
    }
}
