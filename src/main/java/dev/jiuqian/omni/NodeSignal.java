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

    // Tile indices in graphite_frame.png, two columns of 32px frames.
    static int frameTile(int flags,boolean outgoing,int base){
        if((flags&Clip.FAULT)!=0)return 3;
        if((flags&Clip.CARGO)!=0)return 4;
        if((flags&Clip.RESTRICTED)!=0)return 5;
        if((flags&Clip.JOINED)==0 || (flags&(outgoing?Clip.ACTIVE_OUT:Clip.ACTIVE_IN))==0)return base;
        return outgoing?2:1;
    }
}
