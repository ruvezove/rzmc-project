package io.papermc.paper.antixray;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Identity-preserving projection of a packet bundle. Null return means unchanged. */
final class ContextualBundleProjection {
    private ContextualBundleProjection() {}

    static <T> List<T> map(Iterable<T> source,Function<? super T,? extends T> mapper) {
        if (!(source instanceof List<?>)) {
            // An arbitrary iterable may be single-use; keep the original one-pass behavior.
            final List<T> output=new ArrayList<>();
            boolean changed=false;
            for(T original:source){
                final T mapped=mapper.apply(original);
                changed|=mapped!=original;
                if(mapped!=null)output.add(mapped);
            }
            return changed?output:null;
        }
        @SuppressWarnings("unchecked") final List<T> originals=(List<T>)source;
        List<T> output=null;
        int index=0;
        for(T original:originals){
            final T mapped=mapper.apply(original);
            if(output==null&&mapped!=original){
                output=new ArrayList<>(originals.size());
                // Every preceding element mapped to itself. Do not invoke the mapper twice.
                for(T prior:originals.subList(0,index))if(prior!=null)output.add(prior);
            }
            if(output!=null&&mapped!=null)output.add(mapped);
            index++;
        }
        return output;
    }
}
