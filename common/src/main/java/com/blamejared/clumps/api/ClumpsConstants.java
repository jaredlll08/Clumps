package com.blamejared.clumps.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

import java.util.Map;

public class ClumpsConstants {
    
    public static final String CLUMPS_STORED_VALUES_KEY = "ClumpsStoredValues";
    public static final String LEGACY_CLUMPS_STORED_VALUES_KEY = "clumpedMap";
    
    public static final Codec<Map<Integer, Integer>> CLUMPED_MAP_CODEC = Codec.unboundedMap(Codec.STRING.flatXmap(s -> {
        try {
            return DataResult.success(Integer.parseInt(s));
        } catch(NumberFormatException e) {
            return DataResult.error(() -> "Not an integer: " + s);
        }
    }, i -> DataResult.success(i.toString())), Codec.INT);
    
}
