import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Original 32 px animated gold terminal, drawn from signed distances to nested bezels. */
public final class Sprite {
    static final int N=32;
    static int rgb(int a,int b,double s){
        s=Math.min(1,Math.max(0,s));int result=0;
        for(int i=0;i<24;i+=8) result|=((int)Math.round(((a>>i)&255)*(1-s)+((b>>i)&255)*s))<<i;
        return result;
    }
    static int pixel(int x,int y,int frame){
        double a=.375, dx=x-15.5,dy=y-14.5;
        double u=dx*Math.cos(a)-dy*Math.sin(a),v=dx*Math.sin(a)+dy*Math.cos(a);
        double s=Math.abs(u), t=Math.abs(v), m=Math.max(s,t), n=Math.min(s,t);
        double edge=Math.max(m,(s+t-2.5)/1.4);
        double h=0.5+0.5*Math.cos(Math.PI*frame/4);
        double shine=Math.max(0,1-Math.abs((x+y)%38-5*frame)/5.0);
        int c;
        if(edge>11.6){
            double under=Math.max(Math.abs(u+1),Math.abs(v-1.9));
            if(under>11.5||s+t>20.2)return 0;
            c=under>10.7?0x44243a:((int)(u+v+23)%4==0?0xe68338:0x91432b);
        }else if(edge>10.6)c=0x51283a;
        else if(edge>9.45)c=v<0&&t>s||u<0&&s>t?0xfff6c6:0xc06a21;
        else if(edge>7.25){
            c=rgb(0xe58721,0xffe36a,(2.1-u/10-v/9)*.35);
            if(n>5.4)c=n>6.7&&m<8.7?0xffffff:0xffc23c;
            if(n<1.25)c=0x8a4028;
            if(m>8&&n>1.4&&n<3.8)c=rgb(0xffbb29,0xfff8dc,h);
            c=rgb(c,0xfffcdc,shine*.76);
        }else if(m>6.55)c=0xfdeb83;
        else if(m>5.6)c=0x834326;
        else if(m>4.45)c=v+u>0?0xf5b23a:0x64324b;
        else {
            double d=s+t;
            if(d>6.45)c=0x311f46;
            else if(d>4.55)c=rgb(0x7b3b30,0xf5912a,h);
            else if(d>3.1)c=rgb(0xff9822,0xffe461,h);
            else c=rgb(0xffe169,0xfffef0,Math.min(1,1.1-d*.18+h*.45));
            if(n<.65 && m>2.3)c=0xfff9bf;
        }
        return 0xff000000|c;
    }
    public static void main(String[] args)throws Exception{
        BufferedImage img=new BufferedImage(N,N*8,BufferedImage.TYPE_INT_ARGB);
        for(int f=0;f<8;f++)for(int y=0;y<N;y++)for(int x=0;x<N;x++)img.setRGB(x,y+N*f,pixel(x,y,f));
        ImageIO.write(img,"png",new File(args[0]));
    }
}
