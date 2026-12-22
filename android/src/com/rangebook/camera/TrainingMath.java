package com.rangebook.camera;

import java.util.*;

/** Training form bounds, still-air estimates and practice statistics. */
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
    static double tenth(double v){return Math.rint(v*10)/10;}
    static double median(double[] values){
        if(values.length==0)return Double.NaN;
        Arrays.sort(values);
        return (values[values.length/2]+values[(values.length-1)/2])/2;
    }
    /** Same fixed 20 ms steps as performance.flight. Input speed in m/s, angles in degrees, spin in rpm.
     *  Returns estimated carry and lateral finish in yards on level ground, excluding roll. */
    static double[] flight(double speed,double launch,double start,double spin,double axis){
        if(!(speed>0&&speed<=110&&launch>=-90&&launch<90&&Math.abs(start)<=90&&spin>=0&&spin<=20000&&Math.abs(axis)<=180))return null;
        double r=.02135,k=.5*1.225*Math.PI*r*r/.0459,dt=.02;
        double angle=Math.toRadians(launch),direction=Math.toRadians(start),tilt=Math.toRadians(axis);
        double x=0,y=0,z=0,vx=speed*Math.cos(angle),vy=speed*Math.sin(angle),vz=0;
        double surface=spin*Math.PI/30*r;
        for(int i=0;i<800;i++){
            double v=Math.sqrt(vx*vx+vy*vy+vz*vz);
            if(v<.01)break;
            double ratio=Math.max(.04,Math.min(.5,surface/v)),log=Math.log(ratio);
            double drag=.1403-.3406*ratio*log+.3747*Math.pow(ratio,1.5);
            double lift=(.3996+.1583*log+.0379/Math.sqrt(ratio))*Math.min(1,surface/(.04*v));
            double vert=lift*Math.cos(tilt),side=lift*Math.sin(tilt);
            double ax=-k*v*(drag*vx+vert*vy+side*vz);
            double ay=k*v*(vert*vx-drag*vy)-9.81;
            double az=k*v*(side*vx-drag*vz);
            double dx=dt*(vx+ax*dt/2),dy=dt*(vy+ay*dt/2),dz=dt*(vz+az*dt/2);
            if(y+dy<=0){
                double fraction=dy<0?-y/dy:0;
                x+=dx*fraction;z+=dz*fraction;
                return new double[]{tenth((x*Math.cos(direction)-z*Math.sin(direction))/.9144),
                    tenth((z*Math.cos(direction)+x*Math.sin(direction))/.9144)};
            }
            x+=dx;y+=dy;z+=dz;
            vx+=dt*ax;vy+=dt*ay;vz+=dt*az;
            surface*=.9992;
        }
        return null;
    }
}
