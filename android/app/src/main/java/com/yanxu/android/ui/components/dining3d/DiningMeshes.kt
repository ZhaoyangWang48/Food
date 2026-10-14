package com.yanxu.android.ui.components.dining3d

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.*

/** CPU-side, deterministic triangle meshes. Each vertex carries position and a unit normal. */
internal data class DiningMesh(val vertices: FloatArray) {
    val vertexCount: Int get() = vertices.size / 6
    fun buffer(): FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(vertices); position(0) }
    fun isValid(): Boolean = vertices.isNotEmpty() && vertices.size % 18 == 0 &&
        vertices.all(Float::isFinite) && (0 until vertexCount).all { i ->
            val p = i * 6 + 3
            abs(vertices[p] * vertices[p] + vertices[p + 1] * vertices[p + 1] + vertices[p + 2] * vertices[p + 2] - 1f) < .025f
        }
}

internal object DiningMeshes {
    private data class V(val x: Float, val y: Float, val z: Float, val nx: Float, val ny: Float, val nz: Float)
    private class Builder {
        val values = ArrayList<Float>()
        fun vertex(v: V) { values.addAll(listOf(v.x,v.y,v.z,v.nx,v.ny,v.nz)) }
        fun tri(a: V,b: V,c: V) {
            val ux=b.x-a.x;val uy=b.y-a.y;val uz=b.z-a.z
            val vx=c.x-a.x;val vy=c.y-a.y;val vz=c.z-a.z
            val orientation=(uy*vz-uz*vy)*(a.nx+b.nx+c.nx)+(uz*vx-ux*vz)*(a.ny+b.ny+c.ny)+(ux*vy-uy*vx)*(a.nz+b.nz+c.nz)
            vertex(a)
            if(orientation<0f){vertex(c);vertex(b)}else{vertex(b);vertex(c)}
        }
        fun quad(a: V,b: V,c: V,d: V) { tri(a,b,c); tri(a,c,d) }
        fun build() = DiningMesh(values.toFloatArray())
    }
    fun cylinder(segments: Int = 64): DiningMesh {
        val b = Builder()
        repeat(segments) { i ->
            val a = 2 * PI * i / segments; val a1 = 2 * PI * (i+1) / segments
            val x = cos(a).toFloat(); val z = sin(a).toFloat()
            val x1 = cos(a1).toFloat(); val z1 = sin(a1).toFloat()
            b.quad(V(x,-.5f,z,x,0f,z),V(x,.5f,z,x,0f,z),V(x1,.5f,z1,x1,0f,z1),V(x1,-.5f,z1,x1,0f,z1))
            b.tri(V(0f,.5f,0f,0f,1f,0f),V(x,.5f,z,0f,1f,0f),V(x1,.5f,z1,0f,1f,0f))
            b.tri(V(0f,-.5f,0f,0f,-1f,0f),V(x1,-.5f,z1,0f,-1f,0f),V(x,-.5f,z,0f,-1f,0f))
        }
        return b.build()
    }
    fun sphere(rows: Int = 20, columns: Int = 32): DiningMesh {
        val b = Builder()
        fun point(row: Int,column: Int): V {
            val a = PI * row / rows; val p = 2 * PI * column / columns
            val x = (sin(a)*cos(p)).toFloat(); val y = cos(a).toFloat(); val z = (sin(a)*sin(p)).toFloat()
            return V(x,y,z,x,y,z)
        }
        repeat(rows) { r -> repeat(columns) { c ->
            val a=point(r,c); val a1=point(r+1,c); val a2=point(r+1,c+1); val a3=point(r,c+1)
            if(r>0) b.tri(a,a1,a3)
            if(r<rows-1) b.tri(a3,a1,a2)
        } }
        return b.build()
    }
    fun torus(major: Float = .94f, tube: Float = .045f, segments: Int = 64, sides: Int = 10): DiningMesh {
        val b=Builder()
        fun p(i:Int,j:Int):V {
            val a=2*PI*i/segments; val t=2*PI*j/sides
            val nx=(cos(a)*cos(t)).toFloat(); val ny=sin(t).toFloat(); val nz=(sin(a)*cos(t)).toFloat()
            return V((cos(a)*(major+tube*cos(t))).toFloat(),tube*ny,(sin(a)*(major+tube*cos(t))).toFloat(),nx,ny,nz)
        }
        repeat(segments){i->repeat(sides){j->b.quad(p(i,j),p(i+1,j),p(i+1,j+1),p(i,j+1))}}
        return b.build()
    }
    /** Four bevel rings keep the seat upholstery rounded in depth, not just a rounded flat quad. */
    fun cushion(): DiningMesh {
        val b=Builder(); val n=64
        val rings=listOf(Triple(.87f,-.5f,-.70710677f),Triple(1f,-.32f,0f),Triple(1f,.32f,0f),Triple(.87f,.5f,.70710677f))
        fun p(i:Int,r:Int):V {
            val angle=2*PI*(i%n)/n
            // A superellipse has broad flat sides with smooth, generously rounded corners.
            val co=cos(angle).toFloat();val si=sin(angle).toFloat()
            val x=.5f*sign(co)*sqrt(abs(co));val z=.5f*sign(si)*sqrt(abs(si))
            val nx=sign(x)*abs(x).pow(3);val nz=sign(z)*abs(z).pow(3)
            val len=sqrt(nx*nx+nz*nz).coerceAtLeast(.00001f)
            val ring=rings[r];val ny=ring.third;val horizontal=sqrt(1f-ny*ny)
            return V(x*ring.first,ring.second,z*ring.first,nx/len*horizontal,ny,nz/len*horizontal)
        }
        repeat(rings.size-1){r->repeat(n){i->b.quad(p(i,r),p(i,r+1),p(i+1,r+1),p(i+1,r))}}
        repeat(n){i->
            val a=p(i,3);val c=p(i+1,3)
            b.tri(V(0f,.5f,0f,0f,1f,0f),a.copy(nx=0f,ny=1f,nz=0f),c.copy(nx=0f,ny=1f,nz=0f))
            val d=p(i,0);val e=p(i+1,0)
            b.tri(V(0f,-.5f,0f,0f,-1f,0f),e.copy(nx=0f,ny=-1f,nz=0f),d.copy(nx=0f,ny=-1f,nz=0f))
        }
        return b.build()
    }
    /** A bent, bevelled rounded slab. Both its silhouette and its thickness are soft. */
    fun curvedBack():DiningMesh {
        val source=cushion().vertices;val b=Builder()
        fun p(offset:Int):V {
            val x=source[offset];val y=source[offset+2];val depth=source[offset+1]*.10f
            val curve=-.64f*x*x
            // Rotate the seat slab onto XY, then apply a smooth, concave bend in XZ.
            // J^-T updates the normals, preserving correct lighting after this deformation.
            val oldX=source[offset+3];val oldY=source[offset+5];val oldZ=source[offset+4]/.10f
            val nx=oldX+1.28f*x*oldZ;val ny=oldY;val nz=oldZ
            val length=sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(.00001f)
            return V(x,y,depth+curve,nx/length,ny/length,nz/length)
        }
        var i=0
        while(i<source.size){b.tri(p(i),p(i+6),p(i+12));i+=18}
        return b.build()
    }    /** Revolved, rounded rim, with a flat top and smooth normals through its bevel. */
    fun roundedTabletop(segments:Int=96):DiningMesh {
        val b=Builder()
        val profiles=listOf(
            floatArrayOf(.972f,-.5f,.0f,-1f),
            floatArrayOf(.992f,-.36f,.70710677f,-.70710677f),
            floatArrayOf(1f,-.10f,1f,0f),
            floatArrayOf(1f,.10f,1f,0f),
            floatArrayOf(.992f,.36f,.70710677f,.70710677f),
            floatArrayOf(.972f,.5f,0f,1f)
        )
        fun p(i:Int,r:Int):V {
            val a=2*PI*i/segments;val co=cos(a).toFloat();val si=sin(a).toFloat();val v=profiles[r]
            return V(co*v[0],v[1],si*v[0],co*v[2],v[3],si*v[2])
        }
        repeat(profiles.size-1){r->repeat(segments){i->b.quad(p(i,r),p(i,r+1),p(i+1,r+1),p(i+1,r))}}
        repeat(segments){i->
            b.tri(V(0f,.5f,0f,0f,1f,0f),p(i,profiles.lastIndex),p(i+1,profiles.lastIndex))
            b.tri(V(0f,-.5f,0f,0f,-1f,0f),p(i+1,0),p(i,0))
        }
        return b.build()
    }
    fun shadowQuad():DiningMesh {
        val b=Builder()
        b.quad(V(-1f,0f,-1f,0f,1f,0f),V(-1f,0f,1f,0f,1f,0f),V(1f,0f,1f,0f,1f,0f),V(1f,0f,-1f,0f,1f,0f))
        return b.build()
    }
}



