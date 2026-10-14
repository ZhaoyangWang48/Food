package com.yanxu.android.ui.components.dining3d

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class DiningMeshTest {
    private fun meshes()=linkedMapOf(
        "cylinder" to DiningMeshes.cylinder(),
        "sphere" to DiningMeshes.sphere(),
        "ring" to DiningMeshes.torus(),
        "fine ring" to DiningMeshes.torus(.987f,.012f,96,12),
        "rounded tabletop" to DiningMeshes.roundedTabletop(),
        "cushion" to DiningMeshes.cushion(),
        "curved back" to DiningMeshes.curvedBack(),
        "shadow" to DiningMeshes.shadowQuad()
    )
    @Test fun allMeshesHaveFiniteTrianglesAndUnitNormals() {
        meshes().forEach{(name,mesh)->
            assertTrue("$name validates",mesh.isValid())
            assertEquals("$name complete triangles",0,mesh.vertexCount%3)
            assertTrue("$name includes geometry",mesh.vertexCount>=6)
            for(i in 0 until mesh.vertexCount){
                val o=i*6+3;val a=mesh.vertices
                val length=a[o]*a[o]+a[o+1]*a[o+1]+a[o+2]*a[o+2]
                assertEquals("$name normal $i",1f,length,.025f)
            }
        }
    }
    @Test fun allNondegenerateTrianglesFaceTheirNormals() {
        meshes().forEach{(name,mesh)->
            val a=mesh.vertices;var o=0
            while(o<a.size){
                val ux=a[o+6]-a[o];val uy=a[o+7]-a[o+1];val uz=a[o+8]-a[o+2]
                val vx=a[o+12]-a[o];val vy=a[o+13]-a[o+1];val vz=a[o+14]-a[o+2]
                val cx=uy*vz-uz*vy;val cy=uz*vx-ux*vz;val cz=ux*vy-uy*vx
                val area=cx*cx+cy*cy+cz*cz
                if(area>1e-12f){
                    val facing=cx*(a[o+3]+a[o+9]+a[o+15])+cy*(a[o+4]+a[o+10]+a[o+16])+cz*(a[o+5]+a[o+11]+a[o+17])
                    assertTrue("$name triangle ${o/18} has consistent winding",facing>=-1e-6f)
                }
                o+=18
            }
        }
    }
    @Test fun UpholsteryHasDepthRoundedCornersAndAConcaveBack() {
        fun component(mesh:DiningMesh,axis:Int)=mesh.vertices.asList().filterIndexed{index,_->index%6==axis}
        val seat=DiningMeshes.cushion()
        assertTrue(component(seat,1).max()-component(seat,1).min()>.9f)
        val back=DiningMeshes.curvedBack()
        val xs=component(back,0);val ys=component(back,1);val zs=component(back,2)
        assertTrue(xs.max()-xs.min()>.9f)
        assertTrue(ys.max()-ys.min()>.9f)
        assertTrue("the back has genuine curved depth",zs.max()-zs.min()>.20f)
        assertTrue("the back remains slim",zs.max()-zs.min()<.35f)
        val points=back.vertices.asList().chunked(6)
        assertTrue("back silhouette rounds all four corners",points.none{abs(it[0])>.46f&&abs(it[1])>.46f})
        val centre=points.filter{abs(it[0])<.03f}.maxOf{it[2]}
        val wings=points.filter{abs(it[0])>.45f}.maxOf{it[2]}
        assertTrue("back wings wrap toward the table",centre-wings>.10f)
    }
}

