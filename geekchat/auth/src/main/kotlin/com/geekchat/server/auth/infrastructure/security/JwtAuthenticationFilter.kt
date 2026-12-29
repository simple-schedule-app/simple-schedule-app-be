package com.geekchat.server.auth.infrastructure.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class JwtAuthenticationFilter(
    private val accessTokenAuthenticator: AccessTokenAuthenticator,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        extractToken(request)?.let { token ->
            accessTokenAuthenticator.authenticate(token).fold(
                onLeft = { /* invalid token — continue without auth */ },
                onRight = { principal ->
                    val authorities = listOf(SimpleGrantedAuthority("ROLE_${principal.role}"))
                    val auth = UsernamePasswordAuthenticationToken(principal.userId, null, authorities)
                    SecurityContextHolder.getContext().authentication = auth
                },
            )
        }
        filterChain.doFilter(request, response)
    }

    private fun extractToken(request: HttpServletRequest): String? {
        val header = request.getHeader("Authorization") ?: return null
        if (!header.startsWith("Bearer ")) return null
        return header.substring(7)
    }
}
