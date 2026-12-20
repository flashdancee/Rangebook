package com.rangebook.camera;

/** Fit landing positions around the aimline. Units are yards, with one scale for both axes. */
final class LandingScale {
    final double scale,centreX,centreY,midCarry;
    final int tick,sideTicks,lowTick,highTick;
    final double meanSide,meanCarry,major,minor,angle;

    LandingScale(double[] sides,double[] carries,double width,double height,double density){
        if(sides.length!=carries.length||width<=0||height<=0||density<=0)
            throw new IllegalArgumentException();
        int n=sides.length;
        double sx=0,sy=0,half=8,low=n==0?0:carries[0],high=low;
        for(int i=0;i<n;i++){
            sx+=sides[i];sy+=carries[i];
            half=Math.max(half,Math.abs(sides[i]));
            low=Math.min(low,carries[i]);high=Math.max(high,carries[i]);
        }
        meanSide=sx/Math.max(1,n);
        meanCarry=sy/Math.max(1,n);

        // Population covariance, with carry inverted to match the downward screen Y axis.
        double xx=0,yy=0,xy=0;
        if(n>=3){
            for(int i=0;i<n;i++){
                double dx=sides[i]-meanSide,dy=meanCarry-carries[i];
                xx+=dx*dx;yy+=dy*dy;xy+=dx*dy;
            }
            xx/=n;yy/=n;xy/=n;
            half=Math.max(half,Math.abs(meanSide)+Math.sqrt(xx));
            low=Math.min(low,meanCarry-Math.sqrt(yy));
            high=Math.max(high,meanCarry+Math.sqrt(yy));
        }
        double delta=Math.hypot(xx-yy,2*xy);
        major=Math.sqrt((xx+yy+delta)/2);
        minor=Math.sqrt(Math.max(0,(xx+yy-delta)/2));
        angle=Math.toDegrees(Math.atan2(2*xy,xx-yy))/2;

        // Reserve space for the selected dot, then round outward before the final fit.
        centreX=width/2;centreY=height/2;
        double pad=Math.min(10*density,Math.min(width,height)/5);
        double w=width-2*pad,h=height-2*pad;
        double extra=Math.max(0,(12-(high-low))/2);
        double provisional=Math.min(w/(2*half),h/(high-low+2*extra));
        tick=interval(32*density/provisional);
        sideTicks=(int)Math.ceil(half/tick);
        lowTick=(int)Math.floor((low-extra)/tick);
        highTick=(int)Math.ceil((high+extra)/tick);
        midCarry=(lowTick+highTick)*.5*tick;
        scale=Math.min(w/(2.0*sideTicks*tick),h/((highTick-lowTick)*(double)tick));
    }
    private static int interval(double yards){
        for(int tick:new int[]{1,2,5,10,15,20,25,30,40,50,75,100,125,150,200,250,500})
            if(tick>=yards)return tick;
        return (int)Math.ceil(yards/100)*100;
    }
    double x(double side){return centreX+side*scale;}
    double y(double carry){return centreY+(midCarry-carry)*scale;}
}
