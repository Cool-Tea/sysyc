parser grammar SysYParser;

options {
	tokenVocab = SysYLexer;
}

program: compUnit;

compUnit: (decl | funcDef)+;

decl: constDecl | varDecl;

constDecl: CONST INT constDef (COMMA constDef)* SEMICOLON;

constDef:
	IDENT (L_BRACKT constExpr R_BRACKT)* ASSIGN constInitVal;

constInitVal:
	constExpr
	| L_BRACE (constInitVal (COMMA constInitVal)*)? R_BRACE;

varDecl: INT varDef (COMMA varDef)* SEMICOLON;

varDef: IDENT (L_BRACKT constExpr R_BRACKT)* (ASSIGN initVal)?;

initVal: expr | L_BRACE (initVal (COMMA initVal)*)? R_BRACE;

funcDef: (VOID | INT) IDENT L_PAREN funcParams? R_PAREN block;

funcParams: funcParam (COMMA funcParam)*;

funcParam:
	INT IDENT (L_BRACKT R_BRACKT (L_BRACKT expr R_BRACKT)*)?;

block: L_BRACE blockItem* R_BRACE;

blockItem: decl | stmt;

stmt:
	lval ASSIGN expr SEMICOLON
	| expr? SEMICOLON
	| block
	| IF L_PAREN cond R_PAREN stmt (ELSE stmt)?
	| WHILE L_PAREN cond R_PAREN stmt
	| BREAK SEMICOLON
	| CONTINUE SEMICOLON
	| RETURN expr? SEMICOLON;

expr:
	L_PAREN expr R_PAREN
	| lval
	| number
	| IDENT L_PAREN funcArgs? R_PAREN
	| (PLUS | MINUS | NOT) expr
	| expr (MUL | DIV | MOD) expr
	| expr (PLUS | MINUS) expr;

cond:
	L_PAREN cond R_PAREN
	| expr
	| cond (LT | GT | LE | GE) cond
	| cond (EQ | NEQ) cond
	| cond AND cond
	| cond OR cond;

lval: IDENT (L_BRACKT expr R_BRACKT)*;

number: INTEGER_CONST;

funcArgs: funcArg (COMMA funcArg)*;

funcArg: expr;

constExpr: expr;