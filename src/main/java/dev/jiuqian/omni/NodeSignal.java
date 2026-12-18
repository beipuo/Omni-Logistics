package dev.jiuqian.omni;

/** Low-bandwidth public state. A configured direction is not a delivery receipt. */
final class NodeSignal {
    private NodeSignal(){}
    static String state(int flags){
        if((flags&Clip.FAULT)!=0)return "fault";
        if((flags&Clip.CARGO)!=0)return "pending";
        if((flags&Clip.RESTRICTED)!=0)return "restricted";
        if((flags&Clip.JOINED)==0)return "unbound";
        if((flags&Clip.ACTIVE)!=0)return "active";
        return switch(flags&(Clip.SEND|Clip.RECEIVE)){
            case Clip.SEND -> "send";
            case Clip.RECEIVE -> "receive";
            case Clip.SEND|Clip.RECEIVE -> "both";
            default -> "idle";
        };
    }

    static int light(int flags,boolean outgoing){
        if((flags&Clip.FAULT)!=0)return 0xff6056;
        if((flags&Clip.CARGO)!=0)return 0xffd461;
        if((flags&Clip.RESTRICTED)!=0)return 0xc19bed;
        if((flags&Clip.JOINED)==0)return 0x8295a4;
        boolean active=(flags&(outgoing?Clip.ACTIVE_OUT:Clip.ACTIVE_IN))!=0;
        if(outgoing&&(flags&Clip.SEND)!=0)return active?0xffdb98:0xff9244;
        if(!outgoing&&(flags&Clip.RECEIVE)!=0)return active?0xbdfff7:0x40e1cf;
        return 0x365469;
    }
}
