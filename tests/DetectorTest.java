import java.nio.file.Path;
import java.util.Random;

public class DetectorTest {
    public static void main(String[] args){
        var engine=new Pulse(Path.of("out"),"");
        var random=new Random(1701);
        int tp=0,fp=0,fn=0,baseline=0;
        for(int run=0;run<1000;run++){
            int[] train=random.ints(64,100,161).toArray();
            int value=run%2==0?random.nextInt(95,181):random.nextInt(180,361);
            double mean=java.util.Arrays.stream(train).average().orElseThrow();
            boolean anomaly=engine.anomalous(engine.isolation(train,value),value,mean);
            if(value>2.5*mean)baseline++;
            if(run%2==0){if(anomaly)fp++;}
            else if(anomaly)tp++;else fn++;
        }
        System.out.printf("Synthetic steady vs shifted latency: TP=%d FP=%d FN=%d; 2.5x baseline flagged %d%n",tp,fp,fn,baseline);
        if(tp<100||fp>0)throw new AssertionError();
        engine.create("Testing","demo:test",3,500,"");
        String id=engine.list("ids").getFirst();
        for(int i=0;i<32;i++)engine.sample(id,100+i,200);
        engine.sample(id,250,200);
        if(engine.num(id+"score")==0)throw new AssertionError();
        System.out.println("PASS isolation model warmup");
    }
}
