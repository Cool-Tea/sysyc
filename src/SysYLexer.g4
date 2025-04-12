lexer grammar SysYLexer;

CONST: 'const';

INT: 'int';

VOID: 'void';

IF: 'if';

ELSE: 'else';

WHILE: 'while';

BREAK: 'break';

CONTINUE: 'continue';

RETURN: 'return';

PLUS: '+';

MINUS: '-';

MUL: '*';

DIV: '/';

MOD: '%';

ASSIGN: '=';

EQ: '==';

NEQ: '!=';

LT: '<';

GT: '>';

LE: '<=';

GE: '>=';

NOT: '!';

AND: '&&';

OR: '||';

L_PAREN: '(';

R_PAREN: ')';

L_BRACE: '{';

R_BRACE: '}';

L_BRACKT: '[';

R_BRACKT: ']';

COMMA: ',';

SEMICOLON: ';';

fragment NON_DIGIT: [_a-zA-Z];

fragment IDENT_LETTER: NON_DIGIT | [0-9];

IDENT: NON_DIGIT [_0-9a-zA-Z]*; //以下划线或字母开头，仅包含下划线、英文字母大小写、阿拉伯数字

fragment ZERO: '0';

fragment DECIMAL: '-'? [1-9] [0-9]* | ZERO;

fragment OCTAL: ZERO [0-7]+;

fragment HEXADECIMAL: ZERO [xX] [0-9a-fA-F]+;

INTEGER_CONST:
	DECIMAL
	| OCTAL
	| HEXADECIMAL; //数字常量，包含十进制数，0开头的八进制数，0x或0X开头的十六进制数;

WS: [ \r\n\t]+ -> skip;

LINE_COMMENT: '//' .*? '\n' -> skip;

MULTILINE_COMMENT: '/*' .*? '*/' -> skip;