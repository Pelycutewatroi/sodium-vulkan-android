package net.vulkanmod.render.chunk.lod;

import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Conservative screen-space microdetail LOD. The original vertices remain resident.
 * No worker task, upload, allocation, or mesh rebuild is triggered by camera motion.
 * A single render-thread selector is shared by all opaque draw areas.
 */
public final class PeripheralLod {
    public static final int MAX_DETAIL_VERTICES = 8192;
    public static final int MIN_SAVED_QUADS = 24;
    private static final long DEMOTE_NS = 120_000_000L;
    private static final double MARGIN = 0.004;
    private static final double[] PIXEL_AREA = {0, 0.5, 1.0, 2.0};
    private static final double[] PIXEL_SPAN = {0, 2.0, 3.0, 4.0};
    private static final double[] COVERAGE = {0, 0.02, 0.03, 0.05};

    /** Geometry measured from the actual compressed vertices, not the block ID alone. */
    public static final class Detail {
        public final int quads;
        final double minX, minY, minZ, maxX, maxY, maxZ, maxArea, totalArea, maxDiameter;
        private boolean reduced;
        private long lastFrame = Long.MIN_VALUE, eligibleSince = Long.MIN_VALUE;
        Detail(int quads, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
               double maxArea, double totalArea, double maxDiameter) {
            this.quads=quads; this.minX=minX; this.minY=minY; this.minZ=minZ;
            this.maxX=maxX; this.maxY=maxY; this.maxZ=maxZ;
            this.maxArea=maxArea; this.totalArea=totalArea; this.maxDiameter=maxDiameter;
        }
        boolean update(long frame, long now, boolean allowed, boolean stable) {
            if (lastFrame != frame - 1 && lastFrame != frame) {
                reduced = false;
                eligibleSince = Long.MIN_VALUE;
            }
            lastFrame = frame;
            if (!allowed) {
                reduced = false;
                eligibleSince = Long.MIN_VALUE;
            } else if (!reduced) {
                if (!stable) eligibleSince = Long.MIN_VALUE;
                else {
                    if (eligibleSince == Long.MIN_VALUE) eligibleSince = now;
                    if (now - eligibleSince >= DEMOTE_NS) reduced = true;
                }
            }
            return reduced;
        }
    }

    /** Owned by a single terrain builder; reset after its upload snapshot is made. */
    public static final class Accumulator {
        private double minX, minY, minZ, maxX, maxY, maxZ, maxArea, totalArea, maxDiameter;
        private int quads;
        private final double[] xyz = new double[12];
        public void clear() {
            quads=0;
            minX=minY=minZ=Double.POSITIVE_INFINITY;
            maxX=maxY=maxZ=Double.NEGATIVE_INFINITY;
            maxArea=totalArea=maxDiameter=0;
        }
        public Accumulator() { clear(); }
        public void addCompressedQuad(long ptr) {
            double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0,x1=-x0,y1=-x0,z1=-x0;
            for(int i=0;i<4;i++) {
                long p=ptr+16L*i;
                double x=MemoryUtil.memGetShort(p)/2048.0+4.0;
                double y=MemoryUtil.memGetShort(p+2)/2048.0+4.0;
                double z=MemoryUtil.memGetShort(p+4)/2048.0+4.0;
                int j=i*3; xyz[j]=x; xyz[j+1]=y; xyz[j+2]=z;
                x0=Math.min(x0,x); y0=Math.min(y0,y); z0=Math.min(z0,z);
                x1=Math.max(x1,x); y1=Math.max(y1,y); z1=Math.max(z1,z);
            }
            minX=Math.min(minX,x0); minY=Math.min(minY,y0); minZ=Math.min(minZ,z0);
            maxX=Math.max(maxX,x1); maxY=Math.max(maxY,y1); maxZ=Math.max(maxZ,z1);
            // Cover both possible quad triangulations (including non-planar custom models).
            double area=Math.max(triangleArea(0,1,2)+triangleArea(0,2,3),
                                 triangleArea(0,1,3)+triangleArea(1,2,3));
            double dx=x1-x0,dy=y1-y0,dz=z1-z0;
            maxArea=Math.max(maxArea,area);
            totalArea+=area;
            maxDiameter=Math.max(maxDiameter,Math.sqrt(dx*dx+dy*dy+dz*dz));
            quads++;
        }
        private double triangleArea(int a,int b,int c) {
            a*=3;b*=3;c*=3;
            double x=xyz[b]-xyz[a],y=xyz[b+1]-xyz[a+1],z=xyz[b+2]-xyz[a+2];
            double u=xyz[c]-xyz[a],v=xyz[c+1]-xyz[a+1],w=xyz[c+2]-xyz[a+2];
            double i=y*w-z*v,j=z*u-x*w,k=x*v-y*u;
            return 0.5*Math.sqrt(i*i+j*j+k*k);
        }
        public Detail snapshot() {
            if(quads<MIN_SAVED_QUADS) return null;
            return new Detail(quads,minX,minY,minZ,maxX,maxY,maxZ,maxArea,totalArea,maxDiameter);
        }
    }

    /** Only thin vertical decoration faces qualify. Never a flower head, cube, fluid, etc. */
    public static boolean isMicroFace(float minX,float minY,float minZ,float maxX,float maxY,float maxZ) {
        float dx=maxX-minX,dy=maxY-minY,dz=maxZ-minZ;
        float horizontal2=dx*dx+dz*dz;
        return Float.isFinite(horizontal2)&&Float.isFinite(dy)
                && dy>=0.015625f && dy<=0.2505f
                && horizontal2>=0.0001f && horizontal2<=0.0110f;
    }

    private final Matrix4f mvp=new Matrix4f();
    private int mode;
    private long frame,now,previousTime;
    private boolean rapid,valid,havePrevious;
    private double hx,hy,protect,previousX,previousY,previousZ,previousFocal;
    private double cameraX,cameraY,cameraZ;
    // Clip-space rows, their norms and the cross products for the projected area Jacobian.
    private double ax,ay,az,at,bx,by,bz,bt,cx,cy,cz,ct,an,bn,cn;
    private double abx,aby,abz,acx,acy,acz,cbx,cby,cbz;

    public void reset() { havePrevious=false; valid=false; }
    public void begin(Matrix4f modelView,Matrix4f projection,int width,int height,
                      int configuredFov,int mode,int radius,long now,double cameraX,double cameraY,double cameraZ) {
        this.cameraX=cameraX;this.cameraY=cameraY;this.cameraZ=cameraZ;
        frame++;
        this.now=now;
        this.mode=Math.max(0,Math.min(3,mode));
        valid=false;
        if(this.mode==0||width<=0||height<=0||configuredFov<30||configuredFov>=175) {
            havePrevious=false; return;
        }
        // Non-standard/shifted projections are deliberately full-detail.
        if(Math.abs(Math.abs(projection.m23())-1.0)>1e-4 || Math.abs(projection.m33())>1e-4
                || Math.abs(projection.m03())>1e-4 || Math.abs(projection.m13())>1e-4
                || Math.abs(projection.m20())>1e-4 || Math.abs(projection.m21())>1e-4
                || Math.abs(projection.m30())>1e-4 || Math.abs(projection.m31())>1e-4) {
            havePrevious=false; return;
        }
        double nominal=1.0/Math.tan(Math.toRadians(configuredFov)*0.5);
        double focal=Math.abs(projection.m11());
        double horizontal=Math.abs(projection.m00())*width/(double)height;
        // Spyglass, bow and FOV zoom mods: always restore the entire original mesh,
        // regardless of eccentricity. Also reject non-rigid view transformations.
        double s0=norm(modelView.m00(),modelView.m01(),modelView.m02());
        double s1=norm(modelView.m10(),modelView.m11(),modelView.m12());
        double s2=norm(modelView.m20(),modelView.m21(),modelView.m22());
        if(!(focal>0&&horizontal>0&&focal<=nominal*1.001&&horizontal<=nominal*1.001
                && Math.abs(s0-1)<0.01&&Math.abs(s1-1)<0.01&&Math.abs(s2-1)<0.01)) {
            havePrevious=false; return;
        }
        mvp.set(projection).mul(modelView);
        ax=mvp.m00();ay=mvp.m10();az=mvp.m20();at=mvp.m30();
        bx=mvp.m01();by=mvp.m11();bz=mvp.m21();bt=mvp.m31();
        cx=mvp.m03();cy=mvp.m13();cz=mvp.m23();ct=mvp.m33();
        an=norm(ax,ay,az);bn=norm(bx,by,bz);cn=norm(cx,cy,cz);
        if(!(an>0&&bn>0&&cn>0&&Double.isFinite(an+bn+cn+at+bt+ct))) {
            havePrevious=false;return;
        }
        double nx=cx/cn,ny=cy/cn,nz=cz/cn;
        double dt=(now-previousTime)*1e-9;
        rapid=!havePrevious||dt<=0||dt>0.25
                || (nx*previousX+ny*previousY+nz*previousZ)<Math.cos(Math.min(Math.PI,dt*Math.toRadians(120)))
                || focal>previousFocal*1.002;
        previousX=nx;previousY=ny;previousZ=nz;previousTime=now;previousFocal=focal;havePrevious=true;
        hx=width*0.5;hy=height*0.5;
        protect=hy*Math.max(25,Math.min(90,radius))/100.0;
        abx=ay*bz-az*by;aby=az*bx-ax*bz;abz=ax*by-ay*bx;
        acx=ay*cz-az*cy;acy=az*cx-ax*cz;acz=ax*cy-ay*cx;
        cbx=cy*bz-cz*by;cby=cz*bx-cx*bz;cbz=cx*by-cy*bx;
        valid=true;
    }
    public boolean active() { return valid && !rapid; }
    public double cameraX() { return cameraX; }
    public double cameraY() { return cameraY; }
    public double cameraZ() { return cameraZ; }

    private static double norm(double x,double y,double z) {return Math.sqrt(x*x+y*y+z*z);}
    private static double lower(double n,double lo,double hi) {return n/(n<0?lo:hi);}
    private static double upper(double n,double lo,double hi) {return n/(n<0?hi:lo);}
    private double crossNorm(double x,double y) {
        return norm(abx-y*acx-x*cbx,aby-y*acy-x*cby,abz-y*acz-x*cbz);
    }
    /**
     * Returns the number of trailing indices to skip. Relative section origin is
     * supplied using exactly the same camera and encoded offset as the shader.
     */
    public int omittedIndices(Detail d,double sectionX,double sectionY,double sectionZ,boolean needsSplit) {
        if(d==null)return 0;
        if(!valid||rapid||needsSplit||d.quads<MIN_SAVED_QUADS) {
            d.update(frame,now,false,false);return 0;
        }
        double x=sectionX+(d.minX+d.maxX)*0.5,y=sectionY+(d.minY+d.maxY)*0.5,z=sectionZ+(d.minZ+d.maxZ)*0.5;
        double ex=(d.maxX-d.minX)*0.5+MARGIN,ey=(d.maxY-d.minY)*0.5+MARGIN,ez=(d.maxZ-d.minZ)*0.5+MARGIN;
        double w=cx*x+cy*y+cz*z+ct,ew=Math.abs(cx)*ex+Math.abs(cy)*ey+Math.abs(cz)*ez;
        double lo=w-ew,hi=w+ew;
        if(!(lo>1.0&&Double.isFinite(hi))) {d.update(frame,now,false,false);return 0;}
        double a=ax*x+ay*y+az*z+at,ea=Math.abs(ax)*ex+Math.abs(ay)*ey+Math.abs(az)*ez;
        double b=bx*x+by*y+bz*z+bt,eb=Math.abs(bx)*ex+Math.abs(by)*ey+Math.abs(bz)*ez;
        double xl=lower(a-ea,lo,hi),xr=upper(a+ea,lo,hi),yl=lower(b-eb,lo,hi),yr=upper(b+eb,lo,hi);
        if(!(Double.isFinite(xl+xr+yl+yr)&&xr>=-1&&xl<=1&&yr>=-1&&yl<=1)) {
            d.update(frame,now,false,false);return 0;
        }
        // If any part of the optional group intersects the protected circle, keep it all.
        double px=Math.max(0,Math.max(xl,-xr))*hx,py=Math.max(0,Math.max(yl,-yr))*hy;
        double distance2=px*px+py*py;
        double protectedRadius=protect+2.0;
        if(distance2<=protectedRadius*protectedRadius) {d.update(frame,now,false,false);return 0;}
        double maxX=Math.max(Math.abs(xl),Math.abs(xr)),maxY=Math.max(Math.abs(yl),Math.abs(yr));
        // Perspective Jacobian: conservatively bound area and span over the entire AABB.
        double areaScale=Math.max(Math.max(crossNorm(xl,yl),crossNorm(xl,yr)),
                                  Math.max(crossNorm(xr,yl),crossNorm(xr,yr)))*hx*hy/(lo*lo);
        double jx=(an+maxX*cn)*hx/lo,jy=(bn+maxY*cn)*hy/lo;
        double area=d.maxArea*areaScale;
        double span=d.maxDiameter*Math.sqrt(jx*jx+jy*jy);
        double visibleBox=(Math.min(1,xr)-Math.max(-1,xl))*hx*(Math.min(1,yr)-Math.max(-1,yl))*hy;
        // Dense microgeometry should not collectively remove a large part of the image.
        double coverage=d.totalArea*areaScale;
        boolean allowed=area<=PIXEL_AREA[mode] && span<=PIXEL_SPAN[mode]
                && visibleBox>0 && coverage<=Math.min(visibleBox*0.10,hx*hy*4*COVERAGE[mode]);
        boolean stable=allowed && distance2>=(protectedRadius+hy*0.08)*(protectedRadius+hy*0.08)
                && area<=PIXEL_AREA[mode]*0.85 && span<=PIXEL_SPAN[mode]*0.85;
        return d.update(frame,now,allowed,stable)?d.quads*6:0;
    }
}
