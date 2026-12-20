package com.rangebook.camera;

import java.util.Locale;

/** Training form bounds and presentation units. */
final class TrainingMath {
    static String format(double value){
        return value==Math.rint(value)?Long.toString((long)value):String.format(Locale.US,"%.1f",value);
    }
    static String side(double yards){
        if(!Double.isFinite(yards))return "—";
        if(yards==0)return "On line";
        return format(Math.abs(yards))+" yd "+(yards>0?"right":"left");
    }
    static Number parse(String text,int low,int high,boolean integer,boolean optional){
        String s=text.trim().replace(',','.');
        if(s.isEmpty()&&optional)return null;
        if(!s.matches(integer?"-?[0-9]+":"-?(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)"))
            throw new IllegalArgumentException(integer?"Enter a whole number.":"Enter a number.");
        double value=Double.parseDouble(s);
        if(!Double.isFinite(value)||value<low||value>high)
            throw new IllegalArgumentException("Enter a value from "+low+" to "+high+".");
        if(integer)return (int)value;
        return value;
    }
    static boolean wedge(String club){
        return "PW".equals(club)||"SW".equals(club)||"LW".equals(club)||"GW".equals(club);
    }
    static boolean sameStep(String id,int index,String current,int count){
        return !id.isEmpty()&&id.equals(current)&&index==count;
    }
}
