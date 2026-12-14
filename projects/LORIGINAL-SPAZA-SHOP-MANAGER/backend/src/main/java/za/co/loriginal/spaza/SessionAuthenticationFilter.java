package za.co.loriginal.spaza;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Component
public class SessionAuthenticationFilter extends OncePerRequestFilter {
 private final SessionTokenService sessions;
 public SessionAuthenticationFilter(SessionTokenService sessions){this.sessions=sessions;}
 @Override protected boolean shouldNotFilter(HttpServletRequest request){
  return request.getRequestURI().equals("/api/v1/auth/register")||request.getRequestURI().equals("/api/v1/auth/login");
 }
 @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
  String header=request.getHeader("Authorization");
  if(header!=null&&header.startsWith("Bearer ")){
   UUID user=sessions.authenticate(header.substring(7).trim());
   if(user!=null)SecurityContextHolder.getContext().setAuthentication(
    new UsernamePasswordAuthenticationToken(user.toString(),null,List.of()));
  }
  try{chain.doFilter(request,response);}
  finally{SecurityContextHolder.clearContext();}
 }
}
