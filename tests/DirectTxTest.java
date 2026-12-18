/* SNL 68000 installation and FIFO simulation. Pass the binary, vasm -L
 * listing and the stock QIMSI Gold 3.43 Q68_SMSQ.WIN reference image.
 * Copyright 2026 Steve Jennen. SPDX-License-Identifier: BSD-2-Clause
 */
import CPU.MC68000Cpu;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

class DirectTxTest {
    static final int CODE=0x4000, SYS=0x20000, LINK=0x21000, TABLE=0x22000,
        SER=0x23000, DRIVER=0x24000, PORT=0x25000, QUEUE=0x26000, IO=0x27000,
        FILE=0x28000, DATA=0x29001, STACK=0x40000, END=0x600, FIFO=0x1c220;
    static final Map<String,Integer> symbols=new HashMap<>();
    static final int SER1=PORT-0xa0, SER1_BASE=0x1c200, IRQ=0x33000;
    static byte[] image, stock, irqCode;
    int pending, delivered, stockCalls, ser1Calls, txCalls;
    final MC68000Cpu cpu=new MC68000Cpu(1<<21,0,0);
    final int[] a=cpu.addr_regs, d=cpu.data_regs;
    int opens, closes, releases, nativeCalls, sent;
    boolean busy, reject, stalled;

    static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }
    void put(int p,int v) { cpu.writeMemoryLong(p,v); }
    void load(int p,byte[] bytes) { for(byte b:bytes) cpu.writeMemoryByte(p++,b); }
    int get(int p) { return cpu.readMemoryLong(p); }

    DirectTxTest() {
        load(CODE,image);
        put(SYS,0x534d5351);
        cpu.writeMemoryByte(SYS+0xa7,21);
        put(SYS+0x170,0x332e3433);
        put(SYS+0x78,TABLE);
        put(TABLE+4,SER);
        put(SER+4,DRIVER);
        put(SER+0x3c,PORT);
        put(DRIVER-28,0x5351494f);
        put(DRIVER+4,IO);
        load(IO,stock);
        load(IRQ,irqCode);
        put(SYS+0x38,SER1);
        put(SER1+4,IRQ);
        put(SER1+0x50,SER1_BASE);
        cpu.writeMemoryByte(0x1c000,1);
        put(PORT+0x50,FIFO);
        put(PORT+0x7c,QUEUE);
        put(SER+0x2c,QUEUE);
        put(FILE+4,LINK+24);
        put(FILE+0x84,SER);
        cpu.writeMemoryWord(0xd0,0x700);
        cpu.writeMemoryWord(0x700,0x4e75);
    }

    void trap(int op) {
        cpu.pc_reg++;
        if(op==0x4e42) {
            if(d[0]==1) { opens++; a[0]=1; d[0]=busy?-9:0; }
            else { check(d[0]==2,"close"); closes++; d[0]=0; }
            return;
        }
        switch(d[0]) {
            case 0x25 -> { a[6]=SYS; cpu.reg_sr=0x2000; }
            case 0x18 -> a[0]=LINK;
            case 0 -> a[0]=SYS;
            case 0x13 -> d[1]=123;
            case 0x22 -> { if(reject) { d[0]=-9; return; } }
            case 0x19 -> releases++;
            default -> throw new AssertionError("trap "+d[0]);
        }
        d[0]=0;
    }

    int run(String entry) {
        a[7]=STACK-4;
        put(a[7],END);
        cpu.pc_reg=(CODE+symbols.get(entry))/2;
        for(int step=0;step<100000 && cpu.pc_reg*2!=END;step++) {
            int pc=cpu.pc_reg*2, op=cpu.readMemoryWord(pc);
            if (op==0x4e41 || op==0x4e42) { trap(op); continue; }
            if(pc==IRQ) stockCalls++;
            if(pc==IRQ+0x14) {
                if(a[3]==SER1) ser1Calls++;
                else check(stockCalls==1,"unexpected native SER2 receive");
            }
            if(pc==IRQ+0xa4) {
                check(a[3]==PORT,"native TX linkage");
                txCalls++;
            }
            if(pc==IRQ+0x36) {
                check(a[3]==SER1,"native free-space query belongs to SER1");
                d[0]=1; // Model one available slot in the native SER1 buffer.
                cpu.writeMemoryByte(SER1_BASE+8,2);
                cpu.pc_reg+=2;
                continue;
            }
            boolean pop=op==0x1aec && a[4]==FIFO && cpu.readMemoryWord(pc+2)==4;
            if(pop) {
                check(pending>0,"empty FIFO read");
                cpu.writeMemoryByte(FIFO+4,(delivered+59)%251);
            }
            if(pc==RESUME) {
                check(a[0]==SER && a[2]==RESUME && a[3]==PORT && a[4]==IO,"resume context");
                check(d[0]==expectedStatus && d[3]==0 && d[7]==0,"resume status");
                resumes++;
                if(refill!=0) {
                    check(get(RING+0x1c)==get(RING+0x18),"partial publish");
                    put(RING+0x18,refill);
                    refill=expectedStatus=0;
                }
                cpu.pc_reg=get(a[7])/2; a[7]+=4;
                continue;
            }
            if(pc==IO && d[0]==3) {
                check(d[1]==0 && a[0]==SER && a[3]==DRIVER-24,"native read ABI");
                nativeReads++;
                d[0]=0; d[1]=d[2]; a[1]+=d[2];
                cpu.pc_reg=get(a[7])/2; a[7]+=4;
                continue;
            }
            if(pc==IO) {
                check(d[0]==7 && d[1]==0 && a[0]==SER && a[3]==DRIVER-24,"native ABI");
                nativeCalls++;
                d[0]=0; d[1]=d[2]; a[1]+=d[2];
                cpu.pc_reg=get(a[7])/2; a[7]+=4;
                continue;
            }
            if(pc==CODE+symbols.get("tx_send")) {
                boolean pause=sent==91 && !stalled;
                cpu.writeMemoryByte(FIFO+8,pause?0:1);
                stalled|=pause;
            }
            cpu.execute();
            if(pop) {
                delivered++;
                if(--pending==0) cpu.writeMemoryByte(FIFO+8,0x82);
            }
            if(op==0x1499 && a[2]==FIFO)
                check((cpu.readMemoryByte(FIFO)&255)==sent++%251,"byte order");
        }
        check(cpu.pc_reg*2==END && a[7]==STACK,"return frame");
        check(get(DRIVER+4)==IO,"shared dispatch changed");
        return d[0];
    }

    // Simulate the producer by advancing PUT only when input is reactivated.
    static final int RING=0x30000, START=RING+32, CAP=4096, RESUME=0x32000;
    int resumes, nativeReads, refill, expectedStatus;
    void prepareRing(int offset, int available) {
        put(SER+0x28,RING);
        put(PORT+0x78,RING);
        put(SER+0x30,RESUME);
        put(RING,0x80000000);
        put(RING+0x14,START+CAP);
        put(RING+0x1c,START+offset);
        put(RING+0x18,START+(offset+available)%CAP);
        for(int i=0;i<CAP;i++) cpu.writeMemoryByte(START+(offset+i)%CAP,i%251);
        resumes=refill=nativeReads=expectedStatus=0;
    }

    void receive(int offset,int dest,int length,int initiallyAvailable) {
        prepareRing(offset,initiallyAvailable);
        if(initiallyAvailable<length) {
            refill=START+(offset+length)%CAP;
            expectedStatus=-1;
        }
        a[5]=FILE; a[1]=dest; d[2]=length;
        cpu.writeMemoryByte(dest-1,42);
        cpu.writeMemoryByte(dest+length,42);
        check(run("snl_bget")==0 && d[1]==length && a[1]==dest+length,"receive result");
        check(resumes==(length+511)/512+(initiallyAvailable<length?1:0),"reactivation count");
        check(nativeReads==0 && get(RING+0x1c)==START+(offset+length)%CAP,"read pointer");
        check(cpu.readMemoryByte(dest-1)==42 && cpu.readMemoryByte(dest+length)==42,"guards");
        for(int i=0;i<length;i++)
            check((cpu.readMemoryByte(dest+i)&255)==i%251,"receive data at "+i);
    }

    void receiveTests() {
        for(int off:new int[]{0,1,CAP-1,CAP-8,CAP-47})
            for(int dest:new int[]{DATA,DATA+1})
                for(int n:new int[]{1,3,7,8,9,10,11,12,511,512,513,2048})
                    receive(off,dest,n,n+1);
        receive(CAP-17,DATA,512,0);
        receive(CAP-17,DATA+1,512,37);
        for(int addr:new int[]{SER+0x30,SER+0x28,PORT+0x78,RING,RING+0x10,
                                RING+0x14,RING+0x18,RING+0x1c,LINK+0x64,PORT+0x8d}) {
            prepareRing(0,10);
            boolean byteFlag=addr==RING+0x10 || addr==PORT+0x8d;
            int before=byteFlag?cpu.readMemoryByte(addr):get(addr);
            if(byteFlag) cpu.writeMemoryByte(addr,0x80);
            else put(addr,0);
            a[5]=FILE; a[1]=DATA; d[2]=10;
            check(run("snl_bget")==0 && nativeReads==1 && resumes==0,"fallback "+addr);
            check(get(RING+0x1c)==(addr==RING+0x1c?0:START),"fallback consumed data");
            if(byteFlag) cpu.writeMemoryByte(addr,before);
            else put(addr,before);
        }
    }

    // The stock SER1 and TX entries execute from the reference image.
    // Simulate the hardware data and status registers as each byte is read.
    void interrupt(int count) {
        a[3]=SER1;
        a[6]=SYS;
        cpu.reg_sr=0x2200;
        cpu.writeMemoryByte(SER1_BASE+8,get(SER1+0x78)==0?2:0);
        cpu.writeMemoryByte(FIFO+8,0x80 | (count==0 ? 2 : 0));
        pending=count;
        delivered=stockCalls=ser1Calls=txCalls=0;
        run("irq_serial");
        check(a[6]==SYS && ser1Calls==1 && txCalls==1,"native serial chain");
    }

    void irqTests() {
        check(get(SER1+4)==CODE+symbols.get("irq_serial"),"IRQ installed");
        check(get(CODE+symbols.get("irq_original"))==IRQ,"original saved");
        check((cpu.reg_sr&0x700)==0,"interrupt mask restored");
        cpu.writeMemoryByte(PORT+0x88,0xff);
        for(int offset:new int[]{0,7,CAP-1,CAP-100}) {
            for(int n:new int[]{0,1,2,511,512,2048,2051,CAP-1}) {
                prepareRing(offset,0);
                cpu.writeMemoryByte(START+CAP,0x5a);
                interrupt(n);
                check(stockCalls==0 && pending==0 && delivered==n,"IRQ burst");
                check(get(RING+0x18)==START+(offset+n)%CAP,"published write pointer");
                check(get(RING+0x1c)==START+offset,"consumer pointer unchanged");
                check(cpu.readMemoryByte(START+CAP)==0x5a,"ring guard");
                for(int i=0;i<n;i++)
                    check((cpu.readMemoryByte(START+(offset+i)%CAP)&255)==(i+59)%251,"IRQ data");
            }
        }
        for(int off:new int[]{0,19,CAP-2}) {
            prepareRing(off,CAP-3);
            cpu.writeMemoryByte(PORT+0x88,0xff);
            interrupt(5);
            check(delivered==2 && pending==3,"full ring leaves FIFO untouched");
            check(get(RING+0x18)==START+(off+CAP-1)%CAP,"one spare byte");
            check(cpu.readMemoryByte(PORT+0x88)==0 && (cpu.readMemoryByte(FIFO+8)&128)==0,
                  "full ring pauses RX");
            interrupt(3);
            check(delivered==0,"inactive ring");
            // Model the stock reactivation callback after consumption.
            put(RING+0x1c,get(RING+0x18));
            cpu.writeMemoryByte(PORT+0x88,0xff);
            interrupt(3);
            check(delivered==3,"resumed producer");
        }
        prepareRing(0,0);
        for(int flag:new int[]{PORT+0x8d,RING+0x10,RING+0x11,RING+0x13}) {
            cpu.writeMemoryByte(flag,1);
            interrupt(0);
            check(stockCalls==1,"IRQ fallback "+flag);
            cpu.writeMemoryByte(flag,0);
        }
        int ser1Ring=0x35000;
        put(SER1+0x78,ser1Ring);
        put(ser1Ring+0x18,ser1Ring+32);
        put(ser1Ring+0x1c,ser1Ring+32);
        put(ser1Ring+0x14,ser1Ring+96);
        cpu.writeMemoryByte(SER1+0x88,0xff);
        cpu.writeMemoryByte(SER1_BASE+4,65);
        prepareRing(CAP-77,0);
        interrupt(2051);
        check(get(ser1Ring+0x18)==ser1Ring+33 && cpu.readMemoryByte(ser1Ring+32)==65,
              "simultaneous native SER1 receive");
        a[1]=DATA; a[5]=FILE; d[2]=2051;
        check(run("snl_bget")==0 && d[1]==2051,"combined producer and consumer");
        for(int i=0;i<2051;i++)
            check((cpu.readMemoryByte(DATA+i)&255)==(i+59)%251,"combined data");
    }

    void send() {
        for(int i=0;i<2048;i++) cpu.writeMemoryByte(DATA+i,i%251);
        a[5]=FILE; a[1]=DATA; d[2]=2048;
        check(run("snl_bput")==0 && d[1]==2048 && a[1]==DATA,"send result");
    }
    public static void main(String[] args) throws Exception {
        image=Files.readAllBytes(Path.of(args[0]));
        var pattern=Pattern.compile("^(\\w+) +A:([0-9A-Fa-f]+)$");
        for(String line:Files.readAllLines(Path.of(args[1]),StandardCharsets.ISO_8859_1)) {
            var m=pattern.matcher(line);
            if(m.matches()) symbols.put(m.group(1),Integer.parseUnsignedInt(m.group(2),16));
        }
        byte[] disk=Files.readAllBytes(Path.of(args[2]));
        irqCode=Arrays.copyOfRange(disk,156758,156758+238);
        stock=Arrays.copyOfRange(disk,157416,157416+38);
        DirectTxTest t=new DirectTxTest();
        check(t.run("init")==0 && t.get(LINK+0x64)==IO,"stock selection");
        t.irqTests();
        t.receiveTests();
        t.send();
        check(t.sent==2048 && t.stalled && t.nativeCalls==0,"direct and partial");
        t.put(QUEUE+0x18,1);
        t.send();
        check(t.nativeCalls==4 && t.sent==2048,"queued fallback");
        t=new DirectTxTest();
        t.put(IRQ+236,0);
        check(t.run("init")==0 && t.get(SER1+4)==IRQ && t.get(LINK+0x64)==IO,"IRQ mismatch");
        t=new DirectTxTest();
        t.put(SYS+0x38,FILE); t.put(FILE,FILE);
        check(t.run("init")==0 && t.get(SER1+4)==IRQ,"bounded IRQ search");
        t=new DirectTxTest();
        t.put(IO+28,0);
        check(t.run("init")==0 && t.get(LINK+0x64)==0,"signature mismatch");
        t.send();
        check(t.nativeCalls==4,"native fallback");
        t=new DirectTxTest();
        t.put(IO-4,0x53325257);
        check(t.run("init")==-9 && t.closes==1 && t.releases==1,"extension conflict");
        t=new DirectTxTest();
        t.put(SYS+0x48,FILE); t.put(FILE+0x24,0x3534e); t.put(FILE+0x28,0x4c000000);
        check(t.run("init")==-9 && t.opens==0 && t.releases==1,"duplicate");
        t=new DirectTxTest();
        t.busy=true;
        check(t.run("init")==-9 && t.closes==0 && t.releases==1,"busy");
        t=new DirectTxTest();
        t.reject=true;
        check(t.run("init")==-9 && t.closes==1 && t.releases==1 && t.get(SER1+4)==IRQ,"rollback");
        System.out.println("PASS: compiled installation, direct TX, ring RX, fast IRQ, native fallback, failure cleanup");
    }
}
