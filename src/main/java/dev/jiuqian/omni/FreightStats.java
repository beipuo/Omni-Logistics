package dev.jiuqian.omni;

import java.util.Arrays;
import java.util.TreeMap;

/** Server-thread rolling acceptance totals. No packet is sent per operation. */
final class FreightStats {
    private final TreeMap<Long,int[]> data=new TreeMap<>();
    final String[] reason={"idle","idle","idle","idle"};

    private static int plus(int a,int b){return (int)Math.min(Integer.MAX_VALUE,(long)a+Math.max(b,0));}
    void mark(long tick,int kind,int moved,String state){
        reason[kind]=state;
        long sec=tick/20;
        if(!data.isEmpty()&&data.lastKey()>sec)data.clear();
        data.headMap(sec-119,false).clear();
        if(moved<=0)return;
        int[] current=data.computeIfAbsent(sec,k->new int[4]);
        current[kind]=plus(current[kind],moved);
    }
    void reset(){data.clear();Arrays.fill(reason,"idle");}
    int[][] totals(long tick){
        long sec=tick/20;
        int[][] result=new int[3][4];
        int[] times={30,60,120};
        for(var e:data.tailMap(sec-119,true).entrySet()){
            long age=sec-e.getKey();
            if(age<0)continue;
            for(int w=0;w<3;w++)if(age<times[w])
                for(int k=0;k<4;k++)result[w][k]=plus(result[w][k],e.getValue()[k]);
        }
        return result;
    }
}
