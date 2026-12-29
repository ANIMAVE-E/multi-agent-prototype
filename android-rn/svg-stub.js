import React from 'react';
export default function Svg({width,height,viewBox,children}){
 return <svg width={width} height={height} viewBox={viewBox} fill="none">{children}</svg>;}
export const Path=p=><path {...p}/>;
export const Circle=p=><circle {...p}/>;
export const Rect=p=><rect {...p}/>;
export const Line=p=><line {...p}/>;
export const Polyline=p=><polyline {...p}/>;
