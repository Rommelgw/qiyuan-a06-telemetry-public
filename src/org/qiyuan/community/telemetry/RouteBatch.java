package org.qiyuan.community.telemetry;

import java.util.ArrayList;
import java.util.List;

final class RouteBatch<T> {
    private final ArrayList<T> points=new ArrayList<>();

    int size(){return points.size();}
    void add(T point){points.add(point);}
    List<T> snapshot(){return new ArrayList<>(points);}
    boolean discardIfPersisted(List<T> batch,boolean persisted){
        if(!persisted||batch.isEmpty()||points.size()<batch.size()||!points.subList(0,batch.size()).equals(batch))return false;
        points.subList(0,batch.size()).clear();
        return true;
    }
    void clear(){points.clear();}
}
