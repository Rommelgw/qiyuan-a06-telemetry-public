package org.qiyuan.community.telemetry;
/** One pending transition, in RAM only; no initial-P event and no retry queue. */
final class ParkPolicy {
 static int fromManufacturer(Object value){
  if(value==null||!value.getClass().isArray()||java.lang.reflect.Array.getLength(value)<2)return -1;
  Object gear=java.lang.reflect.Array.get(value,0),valid=java.lang.reflect.Array.get(value,1);
  if(!(gear instanceof Integer)||!(valid instanceof Integer))return -1;
  if((Integer)valid==1&&(Integer)gear>=1&&(Integer)gear<=4)return -2; // Stock code reports transitional gears as negative.
  if((Integer)valid!=0)return -1;
  int g=(Integer)gear;
  // Internally only P vs a confirmed non-P matters. Never mix OEM P=1 with Android P=4.
  return g==1?4:g>=2&&g<=4?8:-1;
 }
 private int last=-1;private boolean pending;
 void reset(){last=-1;pending=false;}
 boolean update(int gear){
  if(gear!=1&&gear!=2&&gear!=4&&gear!=8){reset();return false;}
  boolean entered=last!=-1&&last!=4&&gear==4;
  if(gear!=4)pending=false;
  if(entered)pending=true;
  last=gear;return entered;
 }
 boolean pending(){return pending;}
 boolean consume(){boolean result=pending;pending=false;return result;}
}
