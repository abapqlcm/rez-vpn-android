/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.globe

/**
 * GLSL ES 1.00 shaders of the connected "aurora" scene (approved demo v14):
 * cosmic sky with nebula, stars, moon and aurora curtains, snowy mountains,
 * warm sun flare at the globe limb, aurora ring walls around the globe and a
 * lake reflecting it all.  The 2D passes work in the demo's CSS units (a
 * 390 units wide screen, y down, the globe slot top at y = 84) so the
 * shapes match the demo on every screen; see [AuroraScene] for the mapping.
 */
object SceneShaders {
    private const val PREC = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
"""

    /** value noise, fbm and the aurora curtain of the demo (verbatim) */
    private const val NOISE = """
float h21(vec2 p){vec3 p3=fract(vec3(p.xyx)*.1031);p3+=dot(p3,p3.yzx+33.33);return fract((p3.x+p3.y)*p3.z);}
vec2 h22(vec2 p){vec3 p3=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));p3+=dot(p3,p3.yzx+33.33);return fract((p3.xx+p3.yz)*p3.zy);}
float vn(vec2 p){vec2 i=floor(p),f=fract(p);vec2 u=f*f*(3.-2.*f);return mix(mix(h21(i),h21(i+vec2(1.,0.)),u.x),mix(h21(i+vec2(0.,1.)),h21(i+vec2(1.,1.)),u.x),u.y);}
float fbm(vec2 p){float s=0.,a=.5;for(int i=0;i<5;i++){s+=a*vn(p);p=p*2.03+vec2(17.1,9.7);a*=.5;}return s;}
vec3 aurCol(float q){
  vec3 g=vec3(.16,1.,.52),tl=vec3(.10,.86,.78),vi=vec3(.46,.28,1.),mg=vec3(.86,.22,.95);
  return q<.28?mix(g,tl,q/.28):(q<.62?mix(tl,vi,(q-.28)/.34):mix(vi,mg,clamp((q-.62)/.38,0.,1.)));
}
vec3 curtain(float x,float q,float t,float hue){
  float xs=x+q*22.;
  float r1=vn(vec2(xs/16.+t*.32,t*.11));
  float r2=vn(vec2(xs/4.3-t*.75,3.7+t*.05));
  float r3=vn(vec2(xs/1.7+t*.4,9.1));
  float ray=.07+.9*pow(r1,2.)+.7*pow(r2,3.)+.3*pow(r3,4.);
  float len=.45+1.05*r1*r1+.25*r2;
  float on=smoothstep(-.015,.05,q);
  float I=on*exp(-max(q,0.)/len*2.6)*ray;
  I+=exp(min(q,0.)*28.)*(1.-on)*.35*ray;
  float qc=clamp(q/len*.95+hue,0.,1.);
  return aurCol(qc)*I;
}
"""


    /** dense star layer (cell grid); twinkle scaled by uTw (0 = mean brightness) */
    private const val STAR_L = """
float starL(vec2 p,float cell,float thr,float sz,out vec3 tint){
  vec2 g=p/cell,i=floor(g);float h=h21(i+cell*7.31);tint=vec3(1.);if(h<thr)return 0.;
  vec2 o=h22(i+3.7)*.7+.15;vec2 d=(g-i-o)*cell;float b=pow(h21(i+11.3),5.)*.85+.15;
  float tws=.65+.35*sin(uT*(1.3+3.*h21(i+5.1))+h*40.)*uTw;
  float hc=h21(i+21.7);tint=hc<.2?vec3(.75,.62,1.):(hc<.32?vec3(1.,.86,.7):vec3(.82,.9,1.));
  float r=sz*(.6+.8*b);return b*tws*exp(-dot(d,d)/(r*r));
}
"""

    /**
     * Shared mapping of a fragment to demo units.  uRes = render target size
     * (px), uMap.x = demo units per target pixel, uMap.y = demo y of the
     * target's top row.
     */
    private const val MAP = """
uniform vec2 uRes;
uniform vec2 uMap;
vec2 demoP(){return vec2(gl_FragCoord.x*uMap.x,(uRes.y-gl_FragCoord.y)*uMap.x+uMap.y);}
"""

    /** full screen pass at depth 1 (behind everything drawn so far) */
    const val FULL_VS = """
attribute vec2 aCorner;
void main(){gl_Position=vec4(aCorner,1.0,1.0);}
"""

    /**
     * quad given in demo units: uRect = (x0, y0, x1, y1), uMapV = (yTop,
     * screen height in units); depth 1 so the opaque Earth hides it
     */
    const val RECT_VS = """
attribute vec2 aCorner;
uniform vec4 uRect;
uniform vec2 uMapV;
void main(){
  vec2 c=aCorner*0.5+0.5;
  vec2 p=vec2(mix(uRect.x,uRect.z,c.x),mix(uRect.y,uRect.w,c.y));
  gl_Position=vec4(p.x/390.0*2.0-1.0,1.0-2.0*(p.y-uMapV.x)/uMapV.y,1.0,1.0);
}
"""

    /**
     * Static part of the cosmic sky, baked ONCE into a full resolution
     * texture (again only when the surface size or slot changes): nebula /
     * milky way haze and the three dense star layers at their mean twinkle
     * (optimised v14).  Only the sparse sparkle stars stay animated in [SKY_FS].
     */
    val NEBULA_FS = PREC + NOISE + MAP + """
uniform float uT;
const float uTw=0.;
""" + STAR_L + """
void main(){
  vec2 p=demoP();
  vec2 bd=vec2(.86,-.5);float dl=dot(p-vec2(40.,360.),vec2(-bd.y,bd.x))/120.;
  float band=exp(-dl*dl*1.4);
  float neb=fbm(p/90.+vec2(3.,1.))*fbm(p/38.+vec2(0.,7.));
  float neb2=fbm(p/160.+vec2(9.,4.));
  vec3 csm=vec3(.006,.008,.03)+vec3(.01,.02,.06)*(1.-clamp(p.y/844.,0.,1.));
  csm+=vec3(.16,.07,.30)*band*pow(neb,1.8)*1.1+vec3(.05,.10,.26)*pow(neb2,2.5)*.6;
  csm+=vec3(.12,.05,.22)*pow(fbm(p/70.+vec2(1.,5.)),3.5)*smoothstep(400.,40.,p.y)*.6;
  if(p.y<700.){
    vec3 tn;float s;vec3 st=vec3(0.);
    s=starL(p,3.2,.80-.25*band,.32,tn);st+=tn*s*(.35+.6*band);
    s=starL(p+vec2(31.,7.),7.,.86,.45,tn);st+=tn*s*.8;
    s=starL(p+vec2(5.,53.),17.,.88,.62,tn);st+=tn*s*1.1;
    csm+=st*(1.-smoothstep(560.,700.,p.y));
  }
  gl_FragColor=vec4(csm,1.);
}
"""

    /** aurora curtains in the sky (1/4 resolution per axis, bilinear upscale; every frame) */
    val AURORA_FS = PREC + NOISE + MAP + """
uniform float uT;
void main(){
  vec2 p=demoP();float x=p.x;float t=uT;vec3 a=vec3(0.);
  if(p.y<520.){
    float y1=10.+150.*smoothstep(60.,420.,x)+13.*sin(x*.017+t*.23)+16.*(vn(vec2(x/70.+t*.05,1.))-.5);
    a+=curtain(x,(y1-p.y)/150.,t,0.)*1.05*smoothstep(20.,120.,x);
    float y2=128.-80.*smoothstep(0.,330.,x)+10.*sin(x*.023-t*.19+1.)+14.*(vn(vec2(x/60.-t*.04,5.))-.5);
    a+=curtain(x*1.13+300.,(y2-p.y)/105.,t*.9,.22)*.55*(.6+.4*smoothstep(0.,200.,x));
    float y3=248.-40.*smoothstep(0.,180.,x)+9.*sin(x*.03+t*.27+2.)+12.*(vn(vec2(x/50.+t*.06,9.))-.5);
    a+=curtain(x*.9+120.,(y3-p.y)/115.,t*1.1,.05)*.85*(1.-smoothstep(110.,200.,x));
    float y4=232.-20.*smoothstep(260.,390.,x)+8.*sin(x*.028-t*.21);
    a+=curtain(x*1.2+800.,(y4-p.y)/100.,t*1.05,.12)*.7*smoothstep(250.,330.,x);
    a*=.85+.15*sin(t*.6+x*.01);
  }
  gl_FragColor=vec4(1.-exp(-a*1.25),1.);
}
"""

    /**
     * Sky composite (full resolution): the app's gradient blended to the
     * baked cosmic sky (nebula + stars), sparkle stars (twinkle off when
     * uTw = 0), moon, upscaled aurora texture.
     * With uSky = uAur = uMoonA = 0 it is exactly the app's background.
     */
    val SKY_FS = PREC + """
float h21(vec2 p){vec3 p3=fract(vec3(p.xyx)*.1031);p3+=dot(p3,p3.yzx+33.33);return fract((p3.x+p3.y)*p3.z);}
vec2 h22(vec2 p){vec3 p3=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));p3+=dot(p3,p3.yzx+33.33);return fract((p3.xx+p3.yz)*p3.zy);}
""" + MAP + """
uniform float uT;
uniform float uTw;
uniform float uSky;
uniform float uAur;
uniform float uMoonA;
uniform vec2 uMoonC;
uniform sampler2D uStat;
uniform sampler2D uAurT;
uniform sampler2D uMoon;
vec3 appBg(vec2 q){
  float tt=length(vec2((q.x-.5)/.6,(q.y-.3)/.3));
  vec3 c0=vec3(.031,.165,.345),c1=vec3(.020,.102,.227),c2=vec3(.012,.051,.125),c3=vec3(.004,.024,.059);
  return tt<.35?mix(c0,c1,tt/.35):(tt<.65?mix(c1,c2,(tt-.35)/.3):mix(c2,c3,clamp((tt-.65)/.35,0.,1.)));
}
void main(){
  vec2 uv=gl_FragCoord.xy/uRes;
  vec2 q=vec2(uv.x,1.-uv.y);
  vec3 base=appBg(q);
  vec3 col=base;
  if(uSky>0.){
    vec2 p=demoP();
    vec3 csm=texture2D(uStat,uv).rgb+base*.38;
    col=mix(base,csm,uSky);
    if(p.y<700.){
      /* sparse sparkle stars: the only animated stars (the rest is baked) */
      vec3 st=vec3(0.);
      { vec2 g=p/46.,i=floor(g);float h=h21(i+.77);if(h>.83){vec2 d=(g-i-(h22(i+1.3)*.6+.2))*46.;
         float tw=.55+.45*sin(uT*(.9+h21(i+2.)*2.)+h*30.)*uTw+.45*(1.-uTw)*.5;float b=tw*(.5+.5*h21(i+9.));vec3 tc=h21(i+4.)<.45?vec3(.8,.55,1.):vec3(.75,.92,1.);
         float core=exp(-dot(d,d)/1.1);float sp=exp(-abs(d.x)*1.3)*exp(-d.y*d.y*3.)+exp(-abs(d.y)*1.3)*exp(-d.x*d.x*3.);
         st+=tc*b*(core*1.3+sp*.45*smoothstep(8.,0.,length(d)));} }
      col+=st*uSky*(1.-smoothstep(560.,700.,p.y));
    }
    /* moon (NASA CGI Moon Kit texture), lit from the left like the globe */
    float mr=23.;vec2 md=(p-uMoonC)/mr;float mrr=dot(md,md);
    float px=uMap.x/mr;
    if(uMoonA>0.&&mrr<4.){
      col+=vec3(.35,.45,.65)*exp(-max(sqrt(mrr)-1.,0.)*5.)*.10*uMoonA*step(1.,mrr);
      if(mrr<1.+3.*px){
        float z=sqrt(max(1.-mrr,0.));vec3 n=vec3(md.x,-md.y,z);
        vec3 nr=vec3(n.x*cos(.25)+n.z*sin(.25),n.y,-n.x*sin(.25)+n.z*cos(.25));
        vec2 muv=vec2(.5+atan(nr.x,nr.z)/6.2832,.5-asin(clamp(nr.y,-1.,1.))/3.1416);
        vec3 alb=texture2D(uMoon,muv).rgb;
        vec3 Ls=normalize(vec3(-.6,.28,.75));float mu0=max(dot(n,Ls),0.);float mu=max(z,.05);
        float ls=mu0/(mu0+mu)*1.8;float lam=mu0;float lit=mix(lam,ls,.6);
        vec3 mcol=alb*alb*2.3*lit*vec3(1.,.98,.95)+alb*.035*vec3(.5,.6,.9);
        mcol=1.-exp(-mcol*1.3);
        float edge=1.-smoothstep(1.-2.*px,1.+px,sqrt(mrr));
        col=mix(col,mcol,edge*uMoonA);
      }
    }
  }
  if(uAur>0.)col+=texture2D(uAurT,uv).rgb*uAur;
  gl_FragColor=vec4(col,1.);
}
"""

    /**
     * Snowy mountains + pines layer (generated image, straight alpha), night
     * graded and lit by the aurora and the moon.  Premultiplied output.
     */
    val MOUNTAINS_FS = PREC + MAP + """
uniform float uT;
uniform float uLand;
uniform float uYW;
uniform sampler2D uMtn;
void main(){
  vec2 p=demoP();
  float mw=418.,mh=mw*434./1024.;
  float vy=1.-(uYW-p.y)/mh;
  if(vy<0.||vy>1.||p.y>uYW+1.){gl_FragColor=vec4(0.);return;}
  vec4 m=texture2D(uMtn,vec2((p.x+14.)/mw,vy));
  vec3 c=m.rgb;c.g=min(c.g,max(c.r,c.b)*1.08+.02);
  float l=dot(c,vec3(.3,.55,.15));
  vec3 night=pow(mix(vec3(l),c,.38),vec3(1.55))*vec3(.66,.70,.98)*1.05;
  float hi=smoothstep(.45,.95,l);
  float side=smoothstep(130.,20.,p.x)+smoothstep(260.,370.,p.x);
  vec3 aurTint=mix(vec3(.10,.95,.62),vec3(.55,.30,1.),smoothstep(.0,1.,vy*1.4+.15*sin(p.x*.02+uT*.2)));
  night+=aurTint*hi*.30*(.6+.4*side)*(1.-vy*.8);
  night+=vec3(.55,.68,1.)*hi*hi*.10;
  float fogY=smoothstep(.55,1.,vy);night=mix(night,vec3(.03,.05,.12),fogY*.45*(1.-.5*side));
  float a=m.a*uLand;
  gl_FragColor=vec4(night*a,a);
}
"""

    /** warm sun flare on the globe limb (additive) */
    val FLARE_FS = PREC + MAP + """
uniform float uT;
uniform float uFlare;
uniform vec2 uFp;
void main(){
  vec2 p=demoP();vec2 d=p-uFp;float r=length(d);
  vec3 f=vec3(1.,.96,.86)*exp(-r*r/18.)*1.4+vec3(1.,.62,.25)*exp(-r/14.)*.55+vec3(1.,.45,.15)*exp(-r/48.)*.22;
  f+=vec3(1.,.7,.4)*exp(-abs(d.y)*.9)*exp(-abs(d.x)/80.)*.5;
  float an=atan(d.y,d.x);float rays=pow(abs(sin(an*4.+.3)),24.)+.6*pow(abs(sin(an*7.+1.1)),40.);
  f+=vec3(1.,.78,.5)*rays*exp(-r/30.)*.55*(.85+.15*sin(uT*1.7));
  gl_FragColor=vec4(f*uFlare,0.);
}
"""

    /**
     * Lake below the waterline: blurred, rippled reflection of the scene
     * above it (uRefl = low resolution copy), mixed over the frame with
     * alpha = fade * level.  uReflOn = 0 (low power): dark water only.
     */
    val LAKE_FS = PREC + NOISE + MAP + """
uniform float uT;
uniform float uLake;
uniform float uYW;
uniform float uReflOn;
uniform vec2 uScr;
uniform sampler2D uRefl;
vec3 S(vec2 p){return texture2D(uRefl,vec2(p.x/390.,1.-(p.y-uScr.x)/uScr.y)).rgb;}
void main(){
  vec2 p=demoP();float t=uT;
  float d=p.y-uYW;
  if(d<0.){gl_FragColor=vec4(0.);return;}
  float k=clamp(d/120.,0.,1.);
  vec3 water=vec3(.006,.014,.034);
  vec3 lc=water;
  if(uReflOn>0.){
    float wv=sin(p.y*.55+t*1.3+2.*sin(p.x*.021+t*.3))*.6+sin(p.y*1.3-t*1.9+p.x*.013)*.4;
    vec2 rp=vec2(p.x+wv*(.25+1.6*k),uYW-d-.6+wv*.35*k);
    vec3 r=vec3(0.);float ws=0.;
    for(int i=0;i<6;i++){float fi=float(i);float w=exp(-fi*.45);r+=S(rp-vec2(0.,fi*(.35+d*.012)))*w;ws+=w;}
    r/=ws;
    float rough=vn(vec2(p.x*.03,p.y*.12-t*.25));
    float refl=mix(.78,.42,smoothstep(0.,160.,d))*(.85+.3*rough);
    lc+=r*refl*vec3(.86,.96,1.05);
    float gl=pow(vn(vec2(p.x*.05+t*.15,p.y*.5-t*.4)),10.)*smoothstep(0.,30.,d)*(1.-k*.5);
    lc+=r*gl*.7;
  }
  lc+=vec3(.5,.7,1.)*exp(-d*1.6)*.06;
  float fade=1.-smoothstep(150.,330.,d);
  lc+=(h21(gl_FragCoord.xy+fract(t)*91.)-.5)/255.*1.5;
  gl_FragColor=vec4(lc,fade*uLake);
}
"""

    /** aurora ring walls around the globe (open cylinders, depth tested) */
    const val RING_AUR_VS = """
attribute vec3 aPos;
attribute vec2 aUv;
uniform mat4 uModelView;
uniform mat4 uProj;
uniform float uT;
uniform float uSeed;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main(){
  vUv=aUv;vec3 p=aPos;float a=aUv.x*6.2832;float t=uT;float seed=uSeed;
  float w=1.+.035*sin(a*3.+t*.31+seed)+.02*sin(a*7.-t*.52+seed*2.)+.012*sin(a*13.+t*.8);
  p.xz*=w;p.y+=.035*sin(a*2.+t*.23+seed);
  if(aUv.y>.5)p.y+=.05*sin(a*5.+t*.4+seed*3.);
  vN=normalize((uModelView*vec4(p.x,0.,p.z,0.)).xyz);
  vec4 mv=uModelView*vec4(p,1.);vV=normalize(-mv.xyz);
  gl_Position=uProj*mv;
}
"""

    val RING_AUR_FS = PREC + NOISE + """
uniform float uT;
uniform float uA;
uniform float uGain;
uniform float uHue;
uniform float uSeed;
uniform float uCirc;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main(){
  float q=vUv.y*1.25-.1;
  vec3 c=curtain(vUv.x*uCirc+uSeed*500.,q,uT,uHue);
  c*=1.-smoothstep(.72,1.,vUv.y);
  float gap=.25+.75*smoothstep(.18,.62,vn(vec2(vUv.x*9.+uSeed,uT*.04+uSeed)));
  float graze=mix(.95,1.8,1.-abs(dot(normalize(vN),normalize(vV))));
  c*=gap*graze*uGain;
  gl_FragColor=vec4((1.-exp(-c*1.05))*uA,1.);
}
"""

    /** plain textured copy (debug / fallback) */
    val COPY_FS = PREC + """
uniform vec2 uRes;
uniform sampler2D uTex;
void main(){gl_FragColor=texture2D(uTex,gl_FragCoord.xy/uRes);}
"""
}
