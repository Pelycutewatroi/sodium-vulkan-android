package net.vulkanmod.render.chunk.lod;

import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Asset compatibility check once per terrain generation, never in the meshing hot loop. */
public final class PeripheralLodAssets {
    public static final int PINK = 1, WILD = 2;
    private static volatile int supported;
    private record Asset(String path, String sha256) {}
    private static final Asset[] COMMON = {
        new Asset("models/block/flowerbed_1.json", "f99cd0587beb649c0a23e4acc35c1df1150c12f2bb2374acbcc5908b96d874bb"),
        new Asset("models/block/flowerbed_2.json", "64bf8844c2185c84e141510d8b8fc3c259676da5a1e71ca3170d5a8e452fcafb"),
        new Asset("models/block/flowerbed_3.json", "06951dfca47b73d5f37f5e6230cec8c750744ba7a4db1022c6546d4b60fef374"),
        new Asset("models/block/flowerbed_4.json", "a5d31e3f0203c7eba3d98940ade02510e873d0d93c38133f662afbe4b627510a")
    };
    private static final Asset[] PINK_ASSETS = {
        new Asset("blockstates/pink_petals.json", "7560ff61e4e75ea2c83e60a7a20f8444ca2e89861fca4e65659ed59503301b18"),
        new Asset("models/block/pink_petals_1.json", "3abbe4e4ac1dfffc4fb96e6abd0f1fcc9d66240ad296007edf3577b3186bb64f"),
        new Asset("models/block/pink_petals_2.json", "ce9f02bc7fd480abbcbb34143110e5a157597e7c104ffaff9caa27a9b2630581"),
        new Asset("models/block/pink_petals_3.json", "06f9779d5615f0f06a4386965f1fbbcc10221aea95e540a9fc7e2e1caeaf684e"),
        new Asset("models/block/pink_petals_4.json", "def2b6f8f5694ddfaaa95c3150243df29dadf7bdbd70f3eff1d017db36d3fe07"),
        new Asset("textures/block/pink_petals.png", "a64f1e96e947cc395545707e30af62374fc62c5a8515a02057a7a97b2d44dd03"),
        new Asset("textures/block/pink_petals_stem.png", "86622b67af968e48c78539b8d9d958123890af17c5a03f28348015d6f10b42f5")
    };
    private static final Asset[] WILD_ASSETS = {
        new Asset("blockstates/wildflowers.json", "d62d6e39e4ef5abd3e69d52261c3439bb085d46e94720ed4349964b3ea1b0ddb"),
        new Asset("models/block/wildflowers_1.json", "5f018e30cda6554172234f0c1728af28d23bd8eff9ca27bc5f82a0ca94c963d3"),
        new Asset("models/block/wildflowers_2.json", "6c3c567af9df88d2f7d9b94c408211e3ceefe02b4721c1ecf11421a6db170a4e"),
        new Asset("models/block/wildflowers_3.json", "9af172aff91fde1f196ec172fccb176f9b2467959f51048cafc092e349fba619"),
        new Asset("models/block/wildflowers_4.json", "8eb9473b0a984f4a7dff2d89086c93a39a90d046762f0f5d438314e0fde63d95"),
        new Asset("textures/block/wildflowers.png", "b5105f8ae7b1903b835e4d312898f4f2b57e60bae91bc7a33e7a362c8d909145"),
        new Asset("textures/block/wildflowers_stem.png", "86622b67af968e48c78539b8d9d958123890af17c5a03f28348015d6f10b42f5")
    };
    public static int supported() { return supported; }
    public static void refresh(ResourceManager resources, boolean enabled) {
        supported=0;
        if(!enabled||resources==null)return;
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            if(!matches(resources,digest,COMMON))return;
            int flags=0;
            if(matches(resources,digest,PINK_ASSETS))flags|=PINK;
            if(matches(resources,digest,WILD_ASSETS))flags|=WILD;
            supported=flags;
        } catch(Exception e) {
            // Missing/replaced resource, or a resource reload in flight: full geometry.
            supported=0;
        }
    }
    private static boolean matches(ResourceManager resources,MessageDigest digest,Asset[] assets) throws Exception {
        for(Asset asset:assets) {
            var found=resources.getResource(Identifier.withDefaultNamespace(asset.path()));
            if(found.isEmpty())return false;
            try(var in=found.get().open()) {
                byte[] data=in.readNBytes(65537);
                if(data.length>65536||!HexFormat.of().formatHex(digest.digest(data)).equals(asset.sha256()))return false;
            }
            if(asset.path().endsWith(".png")&&resources.getResource(Identifier.withDefaultNamespace(asset.path()+".mcmeta")).isPresent())return false;
        }
        return true;
    }
}
