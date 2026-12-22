package com.rangebook.camera;

/** Workstation checks for Android training, including offline flight calculations. */
public final class TrainingTest {
    private static void invalid(String input,int lo,int hi,boolean whole){
        try{
            TrainingMath.parse(input,lo,hi,whole,false);
            throw new AssertionError("accepted "+input);
        }catch(IllegalArgumentException expected){}
    }
    private static void inputs(){
        // Integer fields must stay JSON integers. Blank handicap, target and loft become null.
        assert TrainingMath.parse("10",10,90,true,false) instanceof Integer;
        assert TrainingMath.parse("90",10,90,true,false).intValue()==90;
        assert TrainingMath.parse("  ",-10,54,false,true)==null;
        assert TrainingMath.parse("-10",-10,54,false,true).doubleValue()==-10;
        assert TrainingMath.parse(" 6,5 ",-10,54,false,true).doubleValue()==6.5;
        assert TrainingMath.parse("450",0,450,false,false).doubleValue()==450;
        assert TrainingMath.parse("0",0,250,false,false).doubleValue()==0;
        invalid("0",1,400,true);invalid("401",1,400,true);invalid("2.5",1,7,true);
        invalid("-10.1",-10,54,false);invalid("54.01",-10,54,false);
        invalid("75.1",0,75,false);invalid("250.01",0,250,false);
        invalid("",0,450,false);invalid("NaN",0,450,false);invalid("2e1",0,450,false);
        for(String code:new String[]{"PW","SW","GW","LW"})assert TrainingMath.wedge(code);
        assert !TrainingMath.wedge("7I")&&!TrainingMath.wedge("DR");
        assert TrainingMath.sameStep("a",2,"a",2);
        assert !TrainingMath.sameStep("a",2,"a",3);
        assert !TrainingMath.sameStep("a",2,"b",2);
        assert !TrainingMath.sameStep("",0,"",0);
    }
    private static void near(double result,double expected){
        assert Math.abs(result-expected)<1e-7:result+" != "+expected;
    }
    private static void flight(){
        // Still-air fixtures calculated independently by performance.flight.
        double[][] fixtures={{65,14,2,2500,-7,227.2,-1.9},{50,16,0,4500,0,157.1,0},
            {57,18,-2,5000,7,185.6,4.3},{37,26,1,8200,10,100.8,7.6},
            {81,11,0,2200,-10,288.4,-18.5},{42,12,0,0,0,68.3,0}};
        for(double[] p:fixtures){
            double[] point=TrainingMath.flight(p[0],p[1],p[2],p[3],p[4]);
            near(point[0],p[5]);near(point[1],p[6]);
            double[] opposite=TrainingMath.flight(p[0],p[1],-p[2],p[3],-p[4]);
            near(opposite[0],p[5]);near(opposite[1],-p[6]);
        }
        assert TrainingMath.flight(0,5,0,3000,0)==null;
        assert TrainingMath.flight(40,90,0,3000,0)==null;
        assert TrainingMath.flight(40,5,0,3000,Double.NaN)==null;
        near(TrainingMath.median(new double[]{150,151,148,149,205}),150);
        near(TrainingMath.median(new double[]{150,151,148,149}),149.5);
        assert Double.isNaN(TrainingMath.median(new double[0]));
    }
    private static void fit(double[] x,double[] y){
        for(double[] size:new double[][]{{190,222},{700,155},{330,300},{146,168},{935,645}}){
            double w=size[0],h=size[1],density=w==935?3:1;
            LandingScale plot=new LandingScale(x,y,w,h,density);
            assert plot.tick>0&&plot.scale>0;
            near(plot.x(0),w/2);
            near(plot.x(1)-plot.x(0),plot.y(0)-plot.y(1));
            near(plot.x(plot.tick)-plot.x(0),plot.y(0)-plot.y(plot.tick));
            for(int i=0;i<x.length;i++){
                assert plot.sideTicks*plot.tick>=Math.abs(x[i]);
                assert plot.lowTick*plot.tick<=y[i]&&plot.highTick*plot.tick>=y[i];
                assert plot.x(x[i])>=8*density&&plot.x(x[i])<=w-8*density;
                assert plot.y(y[i])>=8*density&&plot.y(y[i])<=h-8*density;
            }
            for(int i=0;i<360;i++){
                double angle=Math.toRadians(plot.angle);
                double rx=plot.major*Math.cos(Math.toRadians(i)),ry=plot.minor*Math.sin(Math.toRadians(i));
                double px=plot.x(plot.meanSide)+plot.scale*(rx*Math.cos(angle)-ry*Math.sin(angle));
                double py=plot.y(plot.meanCarry)+plot.scale*(rx*Math.sin(angle)+ry*Math.cos(angle));
                assert px>=0&&px<=w&&py>=0&&py<=h;
            }
        }
    }
    private static void plot(){
        fit(new double[]{0},new double[]{204});
        fit(new double[]{-19,-4,-12},new double[]{147,151.5,149});
        fit(new double[]{22,12,10},new double[]{196,199,195});
        fit(new double[]{-250,0,250},new double[]{0,225,450});
        fit(new double[]{0,0,0},new double[]{-15,0,450});
        fit(new double[]{0,180,180,180},new double[]{15,15,15,15});
        LandingScale group=new LandingScale(new double[]{-2,0,2},new double[]{148,150,152},300,230,1);
        assert group.y(0)>230; // A landing-area zoom need not include the tee.
        near(group.meanSide,0);near(group.meanCarry,150);
        near(group.angle,-45);near(group.major,Math.sqrt(16./3));near(group.minor,0);
        LandingScale oval=new LandingScale(new double[]{-4,0,4,0},new double[]{100,98,100,102},300,230,1);
        near(oval.major,Math.sqrt(8));near(oval.minor,Math.sqrt(2));near(oval.angle,0);
        near(new LandingScale(new double[]{4,5},new double[]{10,11},200,300,1).major,0);
        near(new LandingScale(new double[]{4,4,4},new double[]{10,10,10},200,300,1).major,0);
        assert TrainingMath.side(-3.5).equals("3.5 yd left");
        assert TrainingMath.side(5).equals("5 yd right");
        assert TrainingMath.side(0).equals("On line");
    }
    private static void replay(){
        AutoReplay pending=new AutoReplay();
        long now=5000;
        assert pending.consume("old",now,true)<0;
        pending.arm("a",3.608,now);
        assert pending.consume("other",now+100,true)<0;
        assert pending.consume("a",now+200,true)==3608;
        assert pending.consume("a",now+300,true)<0;
        pending.arm("b",10,now);
        assert pending.consume("b",now+1,false)<0;
        assert pending.consume("b",now+2,true)<0;
        pending.arm("c",4,now);
        assert pending.consume("c",now+30_001,true)<0;
        pending.arm("d",4,now);
        pending.touch(true,now+1000);
        assert pending.id()==null;
        pending.arm("e",4,now+1100);
        assert pending.id()==null;
        pending.touch(false,now+1200);
        pending.arm("f",4,now+1300);
        assert pending.consume("f",now+1500,true)<0;
        pending.arm("g",4,now+4000);
        pending.clear();
        assert pending.consume("g",now+5000,true)<0;
    }
    public static void main(String[] args){
        inputs();flight();plot();replay();
        System.out.println("Training input bounds, flight, medians, session changes, equal-scale landing zoom, spread ellipse and one-time replay passed.");
    }
}
